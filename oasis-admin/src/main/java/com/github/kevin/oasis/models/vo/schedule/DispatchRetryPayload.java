package com.github.kevin.oasis.models.vo.schedule;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * dispatch_queue 中 payload 的结构化内容。
 * 注意：@Builder 会抑制 @Data 的默认构造器，必须显式补充无参/全参构造器，
 * 否则 Jackson 无法反序列化，重试队列会全部解析失败。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DispatchRetryPayload {

    private String triggerParam;

    /**
     * 可重试次数（不含首次下发）。
     */
    private Integer maxRetry;

    /**
     * 最近一次失败原因，便于排障。
     */
    private String lastError;
}
