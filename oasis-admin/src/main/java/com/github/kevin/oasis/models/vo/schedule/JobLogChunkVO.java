package com.github.kevin.oasis.models.vo.schedule;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 执行日志分片展示对象。
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class JobLogChunkVO {

    private Integer seqNo;

    private Long logTime;

    private String logContent;
}
