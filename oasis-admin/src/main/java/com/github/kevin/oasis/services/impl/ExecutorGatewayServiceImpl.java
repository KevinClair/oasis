package com.github.kevin.oasis.services.impl;

import com.github.kevin.oasis.common.BusinessException;
import com.github.kevin.oasis.common.ResponseStatusEnums;
import com.github.kevin.oasis.dao.ApplicationDao;
import com.github.kevin.oasis.dao.ExecutorNodeDao;
import com.github.kevin.oasis.dao.JobFireLogDao;
import com.github.kevin.oasis.dao.JobLogChunkDao;
import com.github.kevin.oasis.models.entity.Application;
import com.github.kevin.oasis.models.entity.ExecutorNode;
import com.github.kevin.oasis.models.entity.JobFireLog;
import com.github.kevin.oasis.models.entity.JobLogChunk;
import com.github.kevin.oasis.models.vo.executor.ExecutorCallbackLogBatchRequest;
import com.github.kevin.oasis.models.vo.executor.ExecutorCallbackLogRequest;
import com.github.kevin.oasis.models.vo.executor.ExecutorCallbackResultRequest;
import com.github.kevin.oasis.models.vo.executor.ExecutorLogStreamRequest;
import com.github.kevin.oasis.models.vo.executor.ExecutorHeartbeatRequest;
import com.github.kevin.oasis.models.vo.executor.ExecutorRegisterRequest;
import com.github.kevin.oasis.services.ExecutorGatewayService;
import com.github.kevin.oasis.utils.HmacSignatureUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 执行器网关服务
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ExecutorGatewayServiceImpl implements ExecutorGatewayService {

    private static final String STATUS_SUCCESS = "SUCCESS";
    private static final String STATUS_FAILED = "FAILED";
    private static final String STATUS_TIMEOUT = "TIMEOUT";
    private static final String STATUS_CANCELLED = "CANCELLED";

    /** 执行器允许回调的结果状态白名单，防止任意字符串污染状态机。 */
    private static final java.util.Set<String> ALLOWED_CALLBACK_STATUS = java.util.Set.of(STATUS_SUCCESS, STATUS_FAILED, STATUS_TIMEOUT);

    /**
     * 单批日志回调允许的最大行数，防止恶意或故障应用一次推送超大请求体。
     */
    private static final int MAX_BATCH_LINES = 500;

    private final ApplicationDao applicationDao;
    private final ExecutorNodeDao executorNodeDao;
    private final JobFireLogDao jobFireLogDao;
    private final JobLogChunkDao jobLogChunkDao;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean register(ExecutorRegisterRequest request) {
        verifyApplication(request.getAppCode(), request.getAppKey());

        ExecutorNode node = ExecutorNode.builder()
                .appCode(request.getAppCode())
                .address(request.getAddress())
                .machineTag(request.getMachineTag())
                .status("ONLINE")
                .lastHeartbeatTime(System.currentTimeMillis())
                .metaJson(request.getMetaJson())
                .build();

        upsertNode(node);
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean heartbeat(ExecutorHeartbeatRequest request) {
        verifyApplication(request.getAppCode(), request.getAppKey());

        ExecutorNode node = ExecutorNode.builder()
                .appCode(request.getAppCode())
                .address(request.getAddress())
                .status("ONLINE")
                .lastHeartbeatTime(System.currentTimeMillis())
                .metaJson(request.getMetaJson())
                .build();

        if (executorNodeDao.selectByAppCodeAndAddress(request.getAppCode(), request.getAddress()) == null) {
            node.setMachineTag("auto-register");
        }
        upsertNode(node);
        return true;
    }

    /**
     * 注册/心跳共用的 upsert：启动线程与心跳线程可能并发注册同一地址，
     * 唯一键冲突时回退为更新，避免把 DuplicateKeyException 抛成 1004 让执行器误判注册失败。
     */
    private void upsertNode(ExecutorNode node) {
        ExecutorNode exist = executorNodeDao.selectByAppCodeAndAddress(node.getAppCode(), node.getAddress());
        if (exist != null) {
            node.setId(exist.getId());
            executorNodeDao.updateHeartbeat(node);
            return;
        }
        try {
            executorNodeDao.insert(node);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            ExecutorNode current = executorNodeDao.selectByAppCodeAndAddress(node.getAppCode(), node.getAddress());
            if (current == null) {
                throw e;
            }
            node.setId(current.getId());
            executorNodeDao.updateHeartbeat(node);
        }
    }

    @Override
    public boolean callbackResult(String appCode, ExecutorCallbackResultRequest request) {
        verifyFireLogOwnership(appCode, request.getFireLogId());

        JobFireLog current = jobFireLogDao.selectById(request.getFireLogId());
        if (current == null) {
            throw new BusinessException(ResponseStatusEnums.FAIL.getCode(), "执行日志不存在");
        }

        if (!ALLOWED_CALLBACK_STATUS.contains(request.getStatus())) {
            throw new BusinessException(ResponseStatusEnums.FAIL.getCode(), "非法的结果状态: " + request.getStatus());
        }

        int incomingAttempt = request.getAttemptNo() == null ? 1 : request.getAttemptNo();
        int currentAttempt = current.getAttemptNo() == null ? 1 : current.getAttemptNo();
        if (incomingAttempt < currentAttempt) {
            // 旧 attempt 的迟到回调直接忽略，避免覆盖新 attempt 的最终状态。
            log.info("ignore stale callback result, fireLogId={}, incomingAttempt={}, currentAttempt={}",
                    request.getFireLogId(), incomingAttempt, currentAttempt);
            return true;
        }
        if (STATUS_SUCCESS.equals(current.getStatus())
                || (incomingAttempt == currentAttempt && isTerminalStatus(current.getStatus()))) {
            // SUCCESS 为最终态；同 attempt 的重复回调按幂等处理。
            return true;
        }

        JobFireLog log = JobFireLog.builder()
                .id(request.getFireLogId())
                .status(request.getStatus())
                .attemptNo(incomingAttempt)
                .finishTime(request.getFinishTime() == null ? System.currentTimeMillis() : request.getFinishTime())
                .executorAddress(request.getExecutorAddress())
                .errorMessage(request.getErrorMessage())
                .build();
        // updateResult 带原子状态守卫；影响行数为 0 说明并发回调已推进到终态，按幂等成功返回，
        // 避免执行器把"被拒绝的重复回调"当作失败而无限重试。
        jobFireLogDao.updateResult(log);
        return true;
    }

    @Override
    public boolean callbackLog(String appCode, ExecutorCallbackLogRequest request) {
        verifyFireLogOwnership(appCode, request.getFireLogId());

        JobLogChunk chunk = JobLogChunk.builder()
                .fireLogId(request.getFireLogId())
                .seqNo(request.getSeqNo())
                .logTime(request.getLogTime())
                .logContent(request.getLogContent())
                .build();
        return jobLogChunkDao.upsert(chunk) > 0;
    }

    @Override
    public boolean callbackLogBatch(String appCode, ExecutorCallbackLogBatchRequest request) {
        verifyFireLogOwnership(appCode, request.getFireLogId());

        List<ExecutorCallbackLogBatchRequest.LogLine> lines = request.getLogs();
        if (lines == null || lines.isEmpty()) {
            return true;
        }
        if (lines.size() > MAX_BATCH_LINES) {
            throw new BusinessException(ResponseStatusEnums.FAIL.getCode(),
                    "单批日志行数超过上限 " + MAX_BATCH_LINES);
        }

        List<JobLogChunk> chunks = lines.stream()
                .map(line -> JobLogChunk.builder()
                        .fireLogId(request.getFireLogId())
                        .seqNo(line.getSeqNo())
                        .logTime(line.getLogTime())
                        .logContent(line.getLogContent())
                        .build())
                .collect(Collectors.toList());
        return jobLogChunkDao.upsertBatch(chunks) > 0;
    }

    @Override
    public boolean logStream(String appCode, ExecutorLogStreamRequest request) {
        verifyFireLogOwnership(appCode, request.getFireLogId());

        List<ExecutorLogStreamRequest.LogLine> lines = request.getLogs();
        if (lines == null || lines.isEmpty()) {
            return true;
        }
        if (lines.size() > MAX_BATCH_LINES) {
            throw new BusinessException(ResponseStatusEnums.FAIL.getCode(),
                    "单批日志行数超过上限 " + MAX_BATCH_LINES);
        }
        if (!request.getSeqNoStart().equals(lines.get(0).getSeqNo())
                || !request.getSeqNoEnd().equals(lines.get(lines.size() - 1).getSeqNo())) {
            throw new BusinessException(ResponseStatusEnums.FAIL.getCode(), "日志 seq_no 范围与内容不一致");
        }

        List<JobLogChunk> chunks = lines.stream()
                .map(line -> JobLogChunk.builder()
                        .fireLogId(request.getFireLogId())
                        .seqNo(line.getSeqNo())
                        .logTime(line.getLogTime())
                        .logContent(line.getLogContent())
                        .build())
                .collect(Collectors.toList());
        return jobLogChunkDao.upsertBatch(chunks) > 0;
    }

    private void verifyApplication(String appCode, String appKey) {
        Application app = applicationDao.selectByAppCode(appCode);
        if (app == null || Boolean.FALSE.equals(app.getStatus())) {
            throw new BusinessException(ResponseStatusEnums.FAIL.getCode(), "应用不存在或已禁用");
        }

        if (app.getAppKey() == null || !HmacSignatureUtil.constantTimeEquals(app.getAppKey(), appKey)) {
            throw new BusinessException(ResponseStatusEnums.FAIL.getCode(), "应用密钥不匹配");
        }
    }

    private void verifyFireLogOwnership(String appCode, Long fireLogId) {
        // 鉴权关闭场景下 appCode 为空，跳过归属校验（仅用于本地调试/兼容）。
        if (appCode == null || appCode.isBlank()) {
            return;
        }
        String fireLogAppCode = jobFireLogDao.selectAppCodeByFireLogId(fireLogId);
        if (fireLogAppCode == null) {
            throw new BusinessException(ResponseStatusEnums.FAIL.getCode(), "执行日志不存在");
        }
        if (!fireLogAppCode.equals(appCode)) {
            throw new BusinessException(ResponseStatusEnums.FAIL.getCode(), "无权限回调该执行日志");
        }
    }

    private boolean isTerminalStatus(String status) {
        return STATUS_SUCCESS.equals(status) || STATUS_FAILED.equals(status)
                || STATUS_TIMEOUT.equals(status) || STATUS_CANCELLED.equals(status);
    }
}
