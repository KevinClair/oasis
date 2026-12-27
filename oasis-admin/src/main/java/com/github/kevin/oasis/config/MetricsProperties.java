package com.github.kevin.oasis.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 指标暴露配置。
 */
@Data
@ConfigurationProperties(prefix = "oasis.metrics")
public class MetricsProperties {

    /**
     * Prometheus 抓取专用静态 token（可选）。
     * 配置后 /actuator/prometheus 额外接受 Authorization: Bearer &lt;scrapeToken&gt;，
     * 便于抓取端使用长期凭证（登录 JWT 会过期，不适合抓取）。
     * 为空时指标端点仅接受登录 JWT，保持默认锁定。
     */
    private String scrapeToken = "";
}
