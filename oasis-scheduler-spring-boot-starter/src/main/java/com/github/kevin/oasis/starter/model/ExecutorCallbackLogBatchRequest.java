package com.github.kevin.oasis.starter.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 批量日志回调请求：一次 HTTP 携带一批日志行，避免逐行回调打爆网关与数据库。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExecutorCallbackLogBatchRequest {

    private Long fireLogId;

    private List<LogLine> logs;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LogLine {

        private Integer seqNo;

        private Long logTime;

        private String logContent;
    }
}
