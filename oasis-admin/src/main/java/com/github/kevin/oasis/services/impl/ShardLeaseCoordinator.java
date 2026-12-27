package com.github.kevin.oasis.services.impl;

import com.github.kevin.oasis.config.SchedulerRuntimeProperties;
import com.github.kevin.oasis.dao.SchedulerNodeDao;
import com.github.kevin.oasis.dao.ShardLeaseDao;
import com.github.kevin.oasis.global.metrics.SchedulerMetrics;
import com.github.kevin.oasis.models.entity.SchedulerNode;
import com.github.kevin.oasis.models.entity.ShardLease;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 分片租约协调器：
 * 1) 上报 scheduler_node 心跳
 * 2) 计算当前节点应持有的分片
 * 3) 基于 shard_lease 进行续租/抢占
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ShardLeaseCoordinator {

    private final SchedulerRuntimeProperties runtimeProperties;
    private final SchedulerNodeDao schedulerNodeDao;
    private final ShardLeaseDao shardLeaseDao;
    private final SchedulerMetrics schedulerMetrics;

    private String localNodeId;
    private String localHost;

    private volatile List<Integer> ownedShardIds = Collections.emptyList();

    @PostConstruct
    public void init() {
        localHost = resolveHost();
        if (runtimeProperties.getSchedulerNodeId() != null && !runtimeProperties.getSchedulerNodeId().isBlank()) {
            localNodeId = runtimeProperties.getSchedulerNodeId().trim();
            return;
        }
        // 默认使用 host:port 作为稳定节点标识，避免节点每次重启都写入新 nodeId。
        localNodeId = localHost + ":" + runtimeProperties.getSchedulerNodePort();
    }

    @Scheduled(fixedDelayString = "${oasis.scheduler.runtime.scheduler-node-heartbeat-interval-ms:1000}")
    public void heartbeatNode() {
        if (!runtimeProperties.isEnabled()) {
            return;
        }

        SchedulerNode node = SchedulerNode.builder()
                .nodeId(localNodeId)
                .host(localHost)
                .port(runtimeProperties.getSchedulerNodePort())
                .status("ONLINE")
                .lastHeartbeatTime(System.currentTimeMillis())
                .build();

        SchedulerNode exist = schedulerNodeDao.selectByNodeId(localNodeId);
        if (exist == null) {
            schedulerNodeDao.insert(node);
        } else {
            schedulerNodeDao.updateHeartbeat(node);
        }
    }

    @Scheduled(fixedDelayString = "${oasis.scheduler.runtime.scheduler-node-heartbeat-interval-ms:1000}")
    public void refreshNodeStatus() {
        long heartbeatBefore = System.currentTimeMillis() - runtimeProperties.getSchedulerNodeHeartbeatTimeoutMs();
        int updated = markOfflineWithDeadlockRetry(heartbeatBefore);
        if (updated > 0) {
            log.info("mark offline scheduler nodes done, count={}", updated);
        }
    }

    /**
     * 范围更新与心跳 upsert 并发时偶发 InnoDB 死锁，做一次重试即可收敛。
     */
    private int markOfflineWithDeadlockRetry(long heartbeatBefore) {
        try {
            return schedulerNodeDao.markOfflineByHeartbeatBefore(heartbeatBefore);
        } catch (DeadlockLoserDataAccessException e) {
            log.warn("mark offline scheduler nodes hit deadlock, retrying once");
            return schedulerNodeDao.markOfflineByHeartbeatBefore(heartbeatBefore);
        }
    }

    @Scheduled(fixedDelayString = "${oasis.scheduler.runtime.shard-lease-renew-interval-ms:1000}")
    public void rebalanceAndRenew() {
        if (!runtimeProperties.isEnabled()) {
            return;
        }

        if (!runtimeProperties.isShardLeaseEnabled()) {
            ownedShardIds = IntStream.range(0, runtimeProperties.getShardCount()).boxed().toList();
            schedulerMetrics.setShardLeaseHolder(!ownedShardIds.isEmpty());
            return;
        }

        long now = System.currentTimeMillis();
        long heartbeatAfter = now - runtimeProperties.getSchedulerNodeHeartbeatTimeoutMs();
        List<SchedulerNode> aliveNodes = schedulerNodeDao.selectAliveNodes(heartbeatAfter);
        if (aliveNodes == null || aliveNodes.isEmpty()) {
            ownedShardIds = Collections.emptyList();
            schedulerMetrics.setShardLeaseHolder(false);
            return;
        }

        List<String> sortedNodeIds = aliveNodes.stream()
                .map(SchedulerNode::getNodeId)
                .sorted()
                .collect(Collectors.toList());
        int nodeCount = sortedNodeIds.size();
        int localIndex = sortedNodeIds.indexOf(localNodeId);
        if (localIndex < 0) {
            // 本节点心跳尚未被集群承认，本轮不参与分片抢占。
            return;
        }

        List<Integer> targetShardIds = new ArrayList<>();
        for (int shardId = 0; shardId < runtimeProperties.getShardCount(); shardId++) {
            if (shardId % nodeCount == localIndex) {
                targetShardIds.add(shardId);
            }
        }

        long expireAt = now + runtimeProperties.getShardLeaseDurationMs();
        synchronizeShards(targetShardIds, expireAt, now);

        ownedShardIds = shardLeaseDao.selectOwnedShardIds(localNodeId, now);
        schedulerMetrics.setShardLeaseHolder(ownedShardIds != null && !ownedShardIds.isEmpty());
    }

    public List<Integer> getOwnedShardIds() {
        return ownedShardIds;
    }

    /**
     * 一次全量查询 + 最多三条批量语句完成分片同步，避免逐分片 N+1 打库：
     * 1) 批量续租仍属于本节点的分片；
     * 2) 批量插入缺失分片（INSERT IGNORE 处理并发竞争）；
     * 3) 仅对已过期且由他节点持有的分片逐条 CAS 接管（仅在节点故障时发生）。
     */
    private void synchronizeShards(List<Integer> targetShardIds, long expireAt, long now) {
        Map<Integer, ShardLease> leaseMap = shardLeaseDao.selectAll().stream()
                .collect(Collectors.toMap(ShardLease::getShardId, Function.identity()));

        shardLeaseDao.renewOwnedShards(localNodeId, expireAt, targetShardIds);

        List<Integer> missingShards = targetShardIds.stream()
                .filter(shardId -> !leaseMap.containsKey(shardId))
                .collect(Collectors.toList());
        if (!missingShards.isEmpty()) {
            shardLeaseDao.insertIgnoreBatch(missingShards, localNodeId, expireAt);
        }

        for (int shardId : targetShardIds) {
            ShardLease lease = leaseMap.get(shardId);
            if (lease == null || localNodeId.equals(lease.getOwnerNodeId())) {
                continue;
            }
            if (lease.getLeaseExpireAt() < now) {
                shardLeaseDao.takeOverExpired(shardId, localNodeId, expireAt, now, lease.getVersion());
            }
        }
    }

    private String resolveHost() {
        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (Exception e) {
            return "127.0.0.1";
        }
    }

    @PreDestroy
    public void onShutdown() {
        if (localNodeId == null || localNodeId.isBlank()) {
            return;
        }
        try {
            // drain：主动释放租约并下线节点，减少等待租约超时带来的接管延迟。
            shardLeaseDao.releaseByOwner(localNodeId, System.currentTimeMillis() - 1);
            schedulerNodeDao.markOfflineByNodeId(localNodeId);
            log.info("scheduler node drain complete, nodeId={}", localNodeId);
        } catch (Exception e) {
            log.warn("scheduler node drain failed, nodeId={}, msg={}", localNodeId, e.getMessage());
        }
    }
}
