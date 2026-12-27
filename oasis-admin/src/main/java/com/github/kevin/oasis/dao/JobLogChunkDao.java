package com.github.kevin.oasis.dao;

import com.github.kevin.oasis.models.entity.JobLogChunk;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface JobLogChunkDao {

    int upsert(JobLogChunk chunk);

    /**
     * 批量 upsert 日志分片，一次写入一批日志行。
     */
    int upsertBatch(@Param("chunks") List<JobLogChunk> chunks);

    /**
     * 按 seqNo 增量查询日志分片，用于实时日志轮询。
     */
    List<JobLogChunk> selectAfterSeq(@Param("fireLogId") Long fireLogId,
                                     @Param("afterSeqNo") Integer afterSeqNo,
                                     @Param("limit") Integer limit);

    /**
     * 删除指定时间之前的日志分片，分批执行。
     */
    int deleteBefore(@Param("cutoffMillis") Long cutoffMillis, @Param("limit") Integer limit);
}
