package com.github.kevin.oasis.services.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.kevin.oasis.common.BusinessException;
import com.github.kevin.oasis.config.SchedulerRuntimeProperties;
import com.github.kevin.oasis.dao.ApplicationDao;
import com.github.kevin.oasis.models.entity.Application;
import com.github.kevin.oasis.models.vo.executor.ExecutorCallbackResultRequest;
import com.github.kevin.oasis.utils.HmacSignatureUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

/**
 * 执行器 HMAC 鉴权单元测试：验签顺序、防重放、时间窗。
 */
@ExtendWith(MockitoExtension.class)
class ExecutorAuthServiceImplTest {

    private static final String APP_CODE = "app";
    private static final String APP_KEY = "secret-key";
    private static final String PATH = "/executor/callback/result";

    @Mock
    private ApplicationDao applicationDao;

    private SchedulerRuntimeProperties properties;
    private ExecutorAuthServiceImpl service;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        properties = new SchedulerRuntimeProperties();
        service = new ExecutorAuthServiceImpl(applicationDao, properties);
    }

    private ExecutorCallbackResultRequest body() {
        ExecutorCallbackResultRequest req = new ExecutorCallbackResultRequest();
        req.setFireLogId(100L);
        req.setStatus("SUCCESS");
        req.setAttemptNo(1);
        return req;
    }

    private MockHttpServletRequest signedRequest(String nonce, long timestamp, String signature, Object body) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setMethod("POST");
        request.setRequestURI(PATH);
        request.addHeader("X-Oasis-App-Code", APP_CODE);
        request.addHeader("X-Oasis-Timestamp", String.valueOf(timestamp));
        request.addHeader("X-Oasis-Nonce", nonce);
        request.addHeader("X-Oasis-Signature", signature);
        return request;
    }

    private String sign(long ts, String nonce, Object body) throws Exception {
        return HmacSignatureUtil.sign(APP_KEY, ts, nonce, "POST", PATH, objectMapper.writeValueAsString(body));
    }

    private void stubApp() {
        when(applicationDao.selectByAppCode(APP_CODE))
                .thenReturn(Application.builder().appCode(APP_CODE).appKey(APP_KEY).status(true).build());
    }

    @Test
    void validSignaturePasses() throws Exception {
        stubApp();
        long ts = System.currentTimeMillis();
        ExecutorCallbackResultRequest body = body();
        MockHttpServletRequest req = signedRequest("n1", ts, sign(ts, "n1", body), body);

        assertEquals(APP_CODE, service.verifyAndGetAppCode(req, body));
    }

    @Test
    void invalidSignatureDoesNotConsumeNonce() throws Exception {
        stubApp();
        long ts = System.currentTimeMillis();
        ExecutorCallbackResultRequest body = body();

        // 伪造签名：验签失败，且不得占用 nonce（防止未认证请求污染防重放缓存）。
        MockHttpServletRequest forged = signedRequest("n2", ts, "deadbeef", body);
        assertThrows(BusinessException.class, () -> service.verifyAndGetAppCode(forged, body));

        // 同一 nonce 的合法请求仍应通过。
        MockHttpServletRequest legit = signedRequest("n2", ts, sign(ts, "n2", body), body);
        assertEquals(APP_CODE, service.verifyAndGetAppCode(legit, body));
    }

    @Test
    void replayWithValidSignatureRejected() throws Exception {
        stubApp();
        long ts = System.currentTimeMillis();
        ExecutorCallbackResultRequest body = body();
        String signature = sign(ts, "n3", body);

        MockHttpServletRequest first = signedRequest("n3", ts, signature, body);
        assertEquals(APP_CODE, service.verifyAndGetAppCode(first, body));

        MockHttpServletRequest replay = signedRequest("n3", ts, signature, body);
        assertThrows(BusinessException.class, () -> service.verifyAndGetAppCode(replay, body));
    }

    @Test
    void timestampOutOfWindowRejected() throws Exception {
        long ts = System.currentTimeMillis() - properties.getExecutorAuthClockSkewMs() - 10_000;
        ExecutorCallbackResultRequest body = body();
        MockHttpServletRequest req = signedRequest("n4", ts, sign(ts, "n4", body), body);

        assertThrows(BusinessException.class, () -> service.verifyAndGetAppCode(req, body));
    }

    @Test
    void authDisabledReturnsNullWithoutHeaders() {
        properties.setExecutorAuthEnabled(false);
        MockHttpServletRequest req = new MockHttpServletRequest();
        assertNull(service.verifyAndGetAppCode(req, body()));
    }

    @Test
    void disabledAppRejected() throws Exception {
        when(applicationDao.selectByAppCode(APP_CODE))
                .thenReturn(Application.builder().appCode(APP_CODE).appKey(APP_KEY).status(false).build());
        long ts = System.currentTimeMillis();
        ExecutorCallbackResultRequest body = body();
        MockHttpServletRequest req = signedRequest("n5", ts, sign(ts, "n5", body), body);

        assertThrows(BusinessException.class, () -> service.verifyAndGetAppCode(req, body));
    }
}
