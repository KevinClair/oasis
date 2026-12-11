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
}
