package com.github.kevin.oasis.services.alarm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class FeishuAlarmNotifierTest {

    private static final String WEBHOOK = "https://open.feishu.cn/open-apis/bot/v2/hook/test-key";
    private static final String CONTENT = "应用: app\n任务: job-10\nHandler: h\n执行日志ID: 123\n"
            + "触发时间: 2026-12-28 00:00:00\n失败原因: boom";

    @Mock
    private RestTemplate restTemplate;

    @Captor
    private ArgumentCaptor<HttpEntity<String>> httpEntityCaptor;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private FeishuAlarmNotifier notifier;

    @BeforeEach
    void setUp() {
        notifier = new FeishuAlarmNotifier(restTemplate, objectMapper);
    }

    @Test
    void sendsInteractiveCardWithAlarmFields() throws Exception {
        when(restTemplate.postForEntity(eq(WEBHOOK), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok("{\"code\":0,\"msg\":\"success\"}"));

        assertTrue(notifier.send(WEBHOOK, "任务执行失败告警", CONTENT));

        verify(restTemplate).postForEntity(eq(WEBHOOK), httpEntityCaptor.capture(), eq(String.class));
        assertEquals(MediaType.APPLICATION_JSON, httpEntityCaptor.getValue().getHeaders().getContentType());

        JsonNode payload = objectMapper.readTree(httpEntityCaptor.getValue().getBody());
        assertEquals("interactive", payload.path("msg_type").asText());
        JsonNode card = payload.path("card");
        assertEquals("任务执行失败告警", card.path("header").path("title").path("content").asText());
        assertEquals("red", card.path("header").path("template").asText());

        String cardText = card.toString();
        assertTrue(cardText.contains("job-10"));
        assertTrue(cardText.contains("2026-12-28 00:00:00"));
        assertTrue(cardText.contains("123"));
        assertTrue(cardText.contains("boom"));
        assertTrue(cardText.contains("fireLogId"));
    }

    @Test
    void acceptsLarkWebhookUrl() {
        String larkUrl = "https://open.larksuite.com/open-apis/bot/v2/hook/test-key";
        when(restTemplate.postForEntity(eq(larkUrl), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok("{\"code\":0}"));

        assertTrue(notifier.send(larkUrl, "title", CONTENT));
    }

    @Test
    void invalidWebhookUrlDoesNotSend() {
        assertFalse(notifier.send("https://example.com/open-apis/bot/v2/hook/test-key", "title", CONTENT));
        assertFalse(notifier.send("admin", "title", CONTENT));
        verifyNoInteractions(restTemplate);
    }

    @Test
    void feishuErrorCodeIsFailure() {
        when(restTemplate.postForEntity(eq(WEBHOOK), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok("{\"code\":19021,\"msg\":\"sign match fail\"}"));

        assertFalse(notifier.send(WEBHOOK, "title", CONTENT));
    }

    @Test
    void httpErrorIsFailure() {
        when(restTemplate.postForEntity(eq(WEBHOOK), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new RestClientException("connection refused"));

        assertFalse(notifier.send(WEBHOOK, "title", CONTENT));
    }

    @Test
    void non2xxResponseIsFailure() {
        when(restTemplate.postForEntity(eq(WEBHOOK), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.status(500).body("error"));

        assertFalse(notifier.send(WEBHOOK, "title", CONTENT));
    }

    @Test
    void registryFindsFeishuChannel() {
        AlarmNotifierRegistry registry = new AlarmNotifierRegistry(List.of(notifier, new ConsoleAlarmNotifier()));

        assertSame(notifier, registry.get("FEISHU"));
        assertSame(notifier, registry.get(" feishu "));
    }
}
