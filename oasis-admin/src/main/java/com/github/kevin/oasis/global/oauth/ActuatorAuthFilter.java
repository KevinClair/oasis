package com.github.kevin.oasis.global.oauth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.kevin.oasis.common.ResponseStatusEnums;
import com.github.kevin.oasis.config.MetricsProperties;
import com.github.kevin.oasis.models.base.Response;
import com.github.kevin.oasis.utils.JwtTokenUtils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Objects;

/**
 * actuator 鉴权过滤器：除健康探针外一律要求登录。
 * <p>
 * 必须用 Servlet Filter 而非 MVC 拦截器：actuator 端点走独立的 HandlerMapping，
 * WebMvcConfigurer 注册的拦截器对其不生效（实测匿名仍可拉取 prometheus 指标）。
 * <p>
 * 例外：配置 oasis.metrics.scrape-token 后，/actuator/prometheus 额外接受
 * Authorization: Bearer &lt;scrapeToken&gt;，供 Prometheus 使用长期抓取凭证；
 * 其余 actuator 端点仍只认登录 JWT。
 */
@Component
@RequiredArgsConstructor
public class ActuatorAuthFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtTokenUtils jwtTokenUtils;

    private final MetricsProperties metricsProperties;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }

        if (path.startsWith("/actuator") && !path.startsWith("/actuator/health")) {
            String token = request.getHeader(HttpHeaders.AUTHORIZATION);
            if (path.equals("/actuator/prometheus") && matchesScrapeToken(token)) {
                filterChain.doFilter(request, response);
                return;
            }
            ResponseStatusEnums status = null;
            if (token == null || token.isEmpty() || !token.startsWith(BEARER_PREFIX)) {
                status = ResponseStatusEnums.NEED_LOGIN;
            } else if (Objects.isNull(jwtTokenUtils.parseToken(token.substring(BEARER_PREFIX.length())))) {
                status = ResponseStatusEnums.INVALID_TOKEN;
            }
            if (status != null) {
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                response.setContentType("application/json;charset=UTF-8");
                response.getWriter().write(objectMapper.writeValueAsString(
                        Response.builder().code(status.getCode()).msg(status.getMsg()).build()));
                return;
            }
        }

        filterChain.doFilter(request, response);
    }

    /**
     * 常数时间比较抓取 token，避免时序侧信道；未配置时一律不匹配。
     */
    private boolean matchesScrapeToken(String authorization) {
        String scrapeToken = metricsProperties.getScrapeToken();
        if (scrapeToken == null || scrapeToken.isBlank()
                || authorization == null || !authorization.startsWith(BEARER_PREFIX)) {
            return false;
        }
        return MessageDigest.isEqual(
                scrapeToken.getBytes(StandardCharsets.UTF_8),
                authorization.substring(BEARER_PREFIX.length()).getBytes(StandardCharsets.UTF_8));
    }
}
