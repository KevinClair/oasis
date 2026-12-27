package com.github.kevin.oasis.models.vo.schedule;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 实时日志轮询响应。
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class JobLogStreamResponse {

    private Long fireLogId;

    private String status;

    private Integer lastSeqNo;

    private List<JobLogChunkVO> records;
}
