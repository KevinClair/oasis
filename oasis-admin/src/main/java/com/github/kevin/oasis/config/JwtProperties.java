package com.github.kevin.oasis.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * JWT 配置属性。
 */
@Data
@ConfigurationProperties(prefix = "oasis.jwt")
public class JwtProperties {

    /** 内置默认密钥。生产环境必须通过 oasis.jwt.secret 覆盖。 */
    public static final String DEFAULT_SECRET = "NdS458GLx79HyRdFrR7MXjcrEfFYDG5euKQXAD4z4g4=";

    /** JWT 签名密钥（Base64编码，至少256位） */
    private String secret = DEFAULT_SECRET;

    /** 使用默认密钥时是否拒绝启动，生产环境建议开启 */
    private boolean failOnDefaultSecret = false;

    /** access token 过期时间（毫秒），默认1天 */
    private long expirationMs = 86400000L;

    /** rememberMe token 过期时间（毫秒），默认7天 */
    private long rememberMeExpirationMs = 604800000L;
}
