package com.github.kevin.oasis.dao;

import com.github.kevin.oasis.models.entity.ShardLease;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface ShardLeaseDao {

    List<ShardLease> selectAll();

    /** 批量插入缺失分片（INSERT IGNORE 处理并发竞争） */
    int insertIgnoreBatch(@Param("shardIds") List<Integer> shardIds,
                          @Param("ownerNodeId") String ownerNodeId,
                          @Param("leaseExpireAt") Long leaseExpireAt);

    /** 批量续租本节点持有且仍属于本节点的分片 */
    int renewOwnedShards(@Param("ownerNodeId") String ownerNodeId,
                         @Param("leaseExpireAt") Long leaseExpireAt,
                         @Param("shardIds") List<Integer> shardIds);

    int takeOverExpired(@Param("shardId") Integer shardId,
                        @Param("ownerNodeId") String ownerNodeId,
                        @Param("leaseExpireAt") Long leaseExpireAt,
                        @Param("nowTime") Long nowTime,
                        @Param("expectedVersion") Long expectedVersion);

    List<Integer> selectOwnedShardIds(@Param("ownerNodeId") String ownerNodeId, @Param("nowTime") Long nowTime);

    int releaseByOwner(@Param("ownerNodeId") String ownerNodeId, @Param("releaseTime") Long releaseTime);
}
