package com.github.kevin.oasis.models.vo.executor;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

/**
 * 增量日志流上报请求。
 * 注意：字段声明顺序必须与执行器 starter 侧模型保持一致，
 * 否则 JSON 序列化结果不同会导致 HMAC 签名校验失败。
 */
@Data
public class ExecutorLogStreamRequest {

    @NotNull(message = "日志ID不能为空")
    private Long fireLogId;

    @NotNull(message = "起始序号不能为空")
    private Integer seqNoStart;

    @NotNull(message = "结束序号不能为空")
    private Integer seqNoEnd;

    @NotEmpty(message = "日志列表不能为空")
    @Valid
    private List<LogLine> logs;

    @Data
    public static class LogLine {

        @NotNull(message = "日志序号不能为空")
        private Integer seqNo;

        @NotNull(message = "日志时间不能为空")
        private Long logTime;

        @NotBlank(message = "日志内容不能为空")
        private String logContent;
    }
}
