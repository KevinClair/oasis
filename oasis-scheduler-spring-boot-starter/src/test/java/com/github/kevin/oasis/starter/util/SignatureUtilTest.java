package com.github.kevin.oasis.starter.util;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 签名工具单元测试。
 * 已知答案向量由独立的 Python hmac/hashlib 实现计算，
 * 保证 starter 与 admin（HmacSignatureUtil）的算法与拼装规则完全一致。
 */
class SignatureUtilTest {

    @Test
    void knownAnswerVectorHeartbeat() {
        String sig = SignatureUtil.sign("test-secret-key-123", 1700000000000L, "abc123",
                "POST", "/executor/registry/heartbeat", "{\"appCode\":\"test\"}");
        assertEquals("04aaaae40d362c9b928b0551b0c612c9de136c80b05f1056ba670453175d3abc", sig);
    }

    @Test
    void knownAnswerVectorInvoke() {
        String sig = SignatureUtil.sign("another-key", 1700000000001L, "n-2",
                "POST", "/oasis-executor/invoke", "{\"fireLogId\":100}");
        assertEquals("c6f4f12b2639810e8b7b42a35a935392c1e178b0dc76f906980582efce86d89c", sig);
    }

    @Test
    void nullBodyTreatedAsEmptyString() {
        String sigNull = SignatureUtil.sign("k", 1L, "n", "POST", "/p", null);
        String sigEmpty = SignatureUtil.sign("k", 1L, "n", "POST", "/p", "");
        assertEquals(sigEmpty, sigNull);
    }

    @Test
    void noncesAreUnique() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            assertTrue(seen.add(SignatureUtil.nonce()));
        }
    }

    @Test
    void constantTimeEqualsWorks() {
        assertTrue(SignatureUtil.constantTimeEquals("abc", "abc"));
        assertFalse(SignatureUtil.constantTimeEquals("abc", "abd"));
        assertFalse(SignatureUtil.constantTimeEquals(null, "abc"));
        assertFalse(SignatureUtil.constantTimeEquals("abc", null));
    }
}
