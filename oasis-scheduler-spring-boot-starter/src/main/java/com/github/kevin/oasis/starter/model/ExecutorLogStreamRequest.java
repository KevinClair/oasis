package com.github.kevin.oasis.starter.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 增量日志流上报请求。
 * 注意：字段声明顺序必须与 admin 侧模型保持一致，否则 HMAC 签名校验失败。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExecutorLogStreamRequest {

    private Long fireLogId;

    private Integer seqNoStart;

    private Integer seqNoEnd;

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
