package com.github.kevin.oasis.starter.client;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.kevin.oasis.starter.autoconfigure.OasisSchedulerProperties;
import com.github.kevin.oasis.starter.model.ExecutorCallbackLogRequest;
import com.github.kevin.oasis.starter.model.ExecutorCallbackLogBatchRequest;
import com.github.kevin.oasis.starter.model.ExecutorCallbackResultRequest;
import com.github.kevin.oasis.starter.model.ExecutorLogStreamRequest;
import com.github.kevin.oasis.starter.model.ExecutorHeartbeatRequest;
import com.github.kevin.oasis.starter.model.ExecutorRegisterRequest;
import com.github.kevin.oasis.starter.util.SignatureUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * HTTP client for Oasis admin callbacks and registry.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OasisAdminClient {

    private final RestTemplate restTemplate;
    private final OasisSchedulerProperties properties;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 请求游标：轮询起始位置，让请求在多个 admin 地址之间均匀分布。
     */
    private final AtomicInteger urlCursor = new AtomicInteger();

    public boolean register(ExecutorRegisterRequest request) {
        return post("/executor/registry/register", request);
    }

    public boolean heartbeat(ExecutorHeartbeatRequest request) {
        return post("/executor/registry/heartbeat", request);
    }

    public boolean callbackResult(ExecutorCallbackResultRequest request) {
        return post("/executor/callback/result", request);
    }

    public boolean callbackLog(ExecutorCallbackLogRequest request) {
        return post("/executor/callback/log", request);
    }

    public boolean callbackLogBatch(ExecutorCallbackLogBatchRequest request) {
        return post("/executor/callback/log/batch", request);
    }

    public boolean logStream(ExecutorLogStreamRequest request) {
        return post("/executor/log-stream", request);
    }

    private boolean post(String path, Object body) {
        String jsonBody;
        try {
            jsonBody = objectMapper.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            log.error("serialize request body failed, path={}", path, e);
            return false;
        }

        List<String> baseUrls = resolveBaseUrls();
        int cursor = Math.floorMod(urlCursor.getAndIncrement(), baseUrls.size());
        for (int attempt = 0; attempt < baseUrls.size(); attempt++) {
            String baseUrl = baseUrls.get((cursor + attempt) % baseUrls.size());
            Boolean result = postOnce(baseUrl, path, jsonBody);
            if (result != null) {
                return result;
            }
            // 传输层失败：切换到下一个 admin 地址重试。
        }
        log.warn("request oasis admin failed on all urls, path={}", path);
        return false;
    }

    /**
     * 单次投递。返回 null 表示传输层失败（应故障切换），否则返回业务结果。
     */
    private Boolean postOnce(String baseUrl, String path, String jsonBody) {
        String url = baseUrl + path;
        try {
            // 所有请求都使用 appKey 对 method/path/bodyHash 进行 HMAC 签名。
            HttpEntity<String> entity = new HttpEntity<>(jsonBody, buildHeaders(path, jsonBody));
            ResponseEntity<Map> response = restTemplate.postForEntity(url, entity, Map.class);
            if (!response.getStatusCode().is2xxSuccessful()) {
                log.warn("request oasis admin failed, url={}, status={}", url, response.getStatusCode().value());
                return null;
            }

            Map<?, ?> data = response.getBody();
            if (data == null) {
                log.warn("request oasis admin empty body, url={}", url);
                return null;
            }

            Object code = data.get("code");
            boolean success = "0000".equals(String.valueOf(code));
            if (!success) {
                log.warn("request oasis admin business failed, url={}, code={}, msg={}", url, code, data.get("msg"));
            }
            return success;
        } catch (Exception e) {
            log.warn("request oasis admin failed, url={}, msg={}", url, e.getMessage());
            return null;
        }
    }

    private List<String> resolveBaseUrls() {
        LinkedHashSet<String> urls = new LinkedHashSet<>();
        urls.add(properties.getAdmin().getBaseUrl());
        if (properties.getAdmin().getBaseUrls() != null) {
            urls.addAll(properties.getAdmin().getBaseUrls());
        }
        urls.removeIf(url -> url == null || url.isBlank());
        if (urls.isEmpty()) {
            urls.add("http://127.0.0.1:8080");
        }
        return new ArrayList<>(urls);
    }

    private HttpHeaders buildHeaders(String path, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        long timestamp = System.currentTimeMillis();
        String nonce = SignatureUtil.nonce();
        String signature = SignatureUtil.sign(properties.getAppKey(), timestamp, nonce, "POST", path, body);

        headers.add("X-Oasis-App-Code", properties.getAppCode());
        headers.add("X-Oasis-Timestamp", String.valueOf(timestamp));
        headers.add("X-Oasis-Nonce", nonce);
        headers.add("X-Oasis-Signature", signature);
        return headers;
    }
}
