package com.github.kevin.oasis.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Web 安全配置。
 */
@Data
@ConfigurationProperties(prefix = "oasis.security")
public class WebSecurityProperties {

    /**
     * 是否信任 X-Forwarded-For / X-Real-IP 请求头。
     * 仅当服务部署在可信反向代理之后时才应开启；
     * 直接暴露时开启会让攻击者伪造来源 IP 绕过登录限流。
     */
    private boolean trustForwardedFor = false;
}
