package com.github.kevin.oasis.services.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.kevin.oasis.config.SchedulerRuntimeProperties;
import com.github.kevin.oasis.models.entity.Application;
import com.github.kevin.oasis.models.vo.executor.ExecutorInvokeRequest;
import com.github.kevin.oasis.services.DispatchResult;
import com.github.kevin.oasis.services.ExecutorInvokeClient;
import com.github.kevin.oasis.utils.HmacSignatureUtil;
import lombok.extern.slf4j.Slf4j;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.util.Timeout;
import org.apache.hc.core5.util.TimeValue;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import jakarta.annotation.PreDestroy;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Admin -> Executor 下发 HTTP 客户端（异步 IO）。
 * RestTemplate 的阻塞 HTTP 调用放入专用 IO 线程池，调度线程不阻塞。
 */
@Component
@Slf4j
public class ExecutorInvokeClientImpl implements ExecutorInvokeClient {

    private final SchedulerRuntimeProperties runtimeProperties;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private volatile RestTemplate restTemplate;
    private final ExecutorService ioPool;

    public ExecutorInvokeClientImpl(SchedulerRuntimeProperties runtimeProperties) {
        this.runtimeProperties = runtimeProperties;
        AtomicInteger seq = new AtomicInteger();
        this.ioPool = new ThreadPoolExecutor(
                Math.max(16, runtimeProperties.getInvokePoolSize()),
                Math.max(32, runtimeProperties.getInvokePoolSize() * 2),
                60L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(4096),
                r -> {
                    Thread t = new Thread(r, "oasis-invoke-io-" + seq.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
    }

    @PreDestroy
    public void shutdown() {
        ioPool.shutdownNow();
    }

    @Override
    public DispatchResult invoke(String address, Application app, Long fireLogId,
                                  Integer attemptNo, String handlerName, String triggerParam,
                                  Integer timeoutSeconds) {
        try {
            ExecutorInvokeRequest request = ExecutorInvokeRequest.builder()
                    .fireLogId(fireLogId)
                    .attemptNo(attemptNo == null ? 1 : attemptNo)
                    .handlerName(handlerName)
                    .triggerParam(triggerParam)
                    .timeoutSeconds(timeoutSeconds)
                    .build();

            String path = normalizeContextPath(runtimeProperties.getExecutorContextPath()) + "/invoke";
            String url = "http://" + address + path;
            String body = objectMapper.writeValueAsString(request);

            HttpEntity<String> entity = new HttpEntity<>(body, buildHeaders(app, path, body));

            // 异步下发：HTTP 调用跑在 IO 线程池，调度线程不阻塞
            Future<ResponseEntity<Map>> future = ioPool.submit(() ->
                    getRestTemplate().postForEntity(url, entity, Map.class));

            ResponseEntity<Map> response;
            try {
                response = future.get(
                        runtimeProperties.getInvokeReadTimeoutMs() + 2000,
                        TimeUnit.MILLISECONDS);
            } catch (TimeoutException | InterruptedException e) {
                // 取消仍在阻塞的 HTTP 任务，及时归还 IO 线程；中断场景恢复中断标记。
                future.cancel(true);
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                throw e;
            }

            if (!response.getStatusCode().is2xxSuccessful()) {
                return DispatchResult.builder()
                        .success(false)
                        .errorMessage("HTTP状态码=" + response.getStatusCode().value())
                        .build();
            }

            Object responseBody = response.getBody();
            if (responseBody instanceof Map<?, ?> map) {
                if (Boolean.TRUE.equals(map.get("accepted"))) {
                    return DispatchResult.builder().success(true).executorAddress(address).build();
                }
                return DispatchResult.builder().success(false).errorMessage("执行器拒绝接收").build();
            }

            return DispatchResult.builder().success(false).errorMessage("执行器响应格式异常").build();
        } catch (TimeoutException e) {
            log.warn("invoke executor timeout, address={}, fireLogId={}", address, fireLogId);
            return DispatchResult.builder().success(false).errorMessage("下发超时").build();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return DispatchResult.builder().success(false).errorMessage("下发被中断").build();
        } catch (Exception e) {
            log.warn("invoke executor failed, address={}, fireLogId={}, msg={}", address, fireLogId, e.getMessage());
            return DispatchResult.builder().success(false).errorMessage(e.getMessage()).build();
        }
    }

    private HttpHeaders buildHeaders(Application app, String path, String body) {
        long timestamp = System.currentTimeMillis();
        String nonce = UUID.randomUUID().toString().replace("-", "");
        String signature = HmacSignatureUtil.sign(app.getAppKey(), timestamp, nonce, "POST", path, body);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-Oasis-App-Code", app.getAppCode());
        headers.add("X-Oasis-Timestamp", String.valueOf(timestamp));
        headers.add("X-Oasis-Nonce", nonce);
        headers.add("X-Oasis-Signature", signature);
        return headers;
    }

    private RestTemplate getRestTemplate() {
        if (restTemplate != null) {
            return restTemplate;
        }
        synchronized (this) {
            if (restTemplate == null) {
                PoolingHttpClientConnectionManager connectionManager = PoolingHttpClientConnectionManagerBuilder.create()
                        .setMaxConnTotal(runtimeProperties.getInvokeHttpMaxConnections())
                        .setMaxConnPerRoute(runtimeProperties.getInvokeHttpMaxConnectionsPerRoute())
                        .build();
                RequestConfig requestConfig = RequestConfig.custom()
                        .setConnectionRequestTimeout(Timeout.ofMilliseconds(runtimeProperties.getInvokeConnectTimeoutMs()))
                        .setConnectTimeout(Timeout.ofMilliseconds(runtimeProperties.getInvokeConnectTimeoutMs()))
                        .setResponseTimeout(Timeout.ofMilliseconds(runtimeProperties.getInvokeReadTimeoutMs()))
                        .build();
                CloseableHttpClient httpClient = HttpClientBuilder.create()
                        .setConnectionManager(connectionManager)
                        .setDefaultRequestConfig(requestConfig)
                        .evictExpiredConnections()
                        .evictIdleConnections(TimeValue.ofSeconds(30))
                        .build();
                HttpComponentsClientHttpRequestFactory requestFactory = new HttpComponentsClientHttpRequestFactory(httpClient);
                restTemplate = new RestTemplate(requestFactory);
            }
        }
        return restTemplate;
    }

    private String normalizeContextPath(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String path = value.startsWith("/") ? value : "/" + value;
        return path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
    }
}
