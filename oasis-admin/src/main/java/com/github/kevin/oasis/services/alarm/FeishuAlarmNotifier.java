package com.github.kevin.oasis.services.alarm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 飞书自定义机器人 Webhook 告警通知器。
 * <p>
 * 接收地址为飞书机器人 Webhook URL，消息格式为 interactive 卡片。
 */
@Component
@Slf4j
public class FeishuAlarmNotifier implements AlarmNotifier {

    private static final String CHANNEL = "FEISHU";
    private static final String FEISHU_HOOK_PATH_PREFIX = "/open-apis/bot/v2/hook/";
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    public FeishuAlarmNotifier() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(10000);
        this.restTemplate = new RestTemplate(factory);
        this.objectMapper = new ObjectMapper();
    }

    FeishuAlarmNotifier(RestTemplate restTemplate, ObjectMapper objectMapper) {
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public String channel() {
        return CHANNEL;
    }

    @Override
    public boolean send(String receiver, String title, String content) {
        List<String> webhookUrls = parseWebhookUrls(receiver);
        if (webhookUrls.isEmpty()) {
            log.warn("飞书告警发送失败：未配置有效的飞书 Webhook URL");
            return false;
        }

        String payload;
        try {
            payload = buildCardPayload(title, content);
        } catch (JsonProcessingException e) {
            log.error("飞书告警卡片序列化失败", e);
            return false;
        }

        boolean anySuccess = false;
        for (String url : webhookUrls) {
            anySuccess |= post(url, payload);
        }
        return anySuccess;
    }

    private boolean post(String url, String payload) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            ResponseEntity<String> response =
                    restTemplate.postForEntity(url, new HttpEntity<>(payload, headers), String.class);
            if (!response.getStatusCode().is2xxSuccessful()) {
                log.warn("飞书告警发送失败：HTTP status={}", response.getStatusCode());
                return false;
            }
            return isSuccessBody(response.getBody());
        } catch (RestClientException e) {
            log.warn("飞书告警发送失败：url={}, error={}", url, e.getMessage());
            return false;
        }
    }

    private boolean isSuccessBody(String body) {
        if (body == null || body.isBlank()) {
            return true;
        }
        try {
            JsonNode node = objectMapper.readTree(body);
            if (node.has("code")) {
                return node.get("code").asInt(-1) == 0;
            }
            if (node.has("StatusCode")) {
                return node.get("StatusCode").asInt(-1) == 0;
            }
            return true;
        } catch (Exception e) {
            // HTTP 已成功但响应体非 JSON 时，不将通知判定为失败。
            return true;
        }
    }

    private List<String> parseWebhookUrls(String receiver) {
        if (receiver == null || receiver.isBlank()) {
            return List.of();
        }
        return Arrays.stream(receiver.split(","))
                .map(String::trim)
                .filter(this::isFeishuWebhookUrl)
                .distinct()
                .toList();
    }

    private boolean isFeishuWebhookUrl(String value) {
        try {
            URI uri = URI.create(value);
            if (!"https".equalsIgnoreCase(uri.getScheme())) {
                return false;
            }
            String host = uri.getHost();
            if (!"open.feishu.cn".equalsIgnoreCase(host) && !"open.larksuite.com".equalsIgnoreCase(host)) {
                return false;
            }
            String path = uri.getPath();
            return path != null && path.startsWith(FEISHU_HOOK_PATH_PREFIX)
                    && path.length() > FEISHU_HOOK_PATH_PREFIX.length();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private String buildCardPayload(String title, String content) throws JsonProcessingException {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("msg_type", "interactive");

        ObjectNode card = root.putObject("card");
        card.putObject("config").put("wide_screen_mode", true);

        ObjectNode header = card.putObject("header");
        header.put("template", "red");
        header.putObject("title")
                .put("tag", "plain_text")
                .put("content", title == null || title.isBlank() ? "告警通知" : title);

        ArrayNode elements = card.putArray("elements");
        ObjectNode fieldElement = elements.addObject();
        fieldElement.put("tag", "div");
        ArrayNode fields = fieldElement.putArray("fields");
        addField(fields, "任务名称", extractField(content, "任务", "未知"));
        addField(fields, "触发时间", extractField(content, "触发时间", LocalDateTime.now().format(TIME_FORMATTER)));
        addField(fields, "fireLogId", extractField(content, "执行日志ID", "未知"));

        ObjectNode reasonElement = elements.addObject();
        reasonElement.put("tag", "div");
        reasonElement.putObject("text")
                .put("tag", "lark_md")
                .put("content", "**失败原因**\n" + extractField(content, "失败原因",
                        content == null || content.isBlank() ? "未知" : content));

        return objectMapper.writeValueAsString(root);
    }

    private void addField(ArrayNode fields, String label, String value) {
        ObjectNode field = fields.addObject();
        field.put("is_short", true);
        field.putObject("text")
                .put("tag", "lark_md")
                .put("content", "**" + label + "**\n" + value);
    }

    private String extractField(String content, String label, String fallback) {
        if (content == null || content.isBlank()) {
            return fallback;
        }
        String valuePattern = "失败原因".equals(label) ? "([\\s\\S]+)" : "(.+)";
        Pattern pattern = Pattern.compile("(?m)^" + Pattern.quote(label) + "\\s*[:：]\\s*" + valuePattern);
        Matcher matcher = pattern.matcher(content);
        if (matcher.find()) {
            return matcher.group(1).trim();
        }
        return fallback;
    }
}
