package com.github.kevin.oasis.global.oauth;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LoginRateLimiterTest {

    @Test
    void allowsRequestsWithinLimit() {
        LoginRateLimiter limiter = new LoginRateLimiter();
        for (int i = 0; i < 10; i++) {
            assertTrue(limiter.tryAcquire("192.168.1.1"), "attempt " + (i + 1));
        }
    }

    @Test
    void blocksAfterExceedingLimit() {
        LoginRateLimiter limiter = new LoginRateLimiter();
        String ip = "10.0.0.1";
        // First 10 should succeed
        for (int i = 0; i < 10; i++) {
            assertTrue(limiter.tryAcquire(ip), "attempt " + (i + 1));
        }
        // 11th should be blocked
        assertFalse(limiter.tryAcquire(ip));
    }

    @Test
    void blockSurvivesCountingWindowReset() throws Exception {
        LoginRateLimiter limiter = new LoginRateLimiter();
        String ip = "10.0.0.9";
        for (int i = 0; i < 10; i++) {
            assertTrue(limiter.tryAcquire(ip));
        }
        // 第 11 次触发 5 分钟封锁
        assertFalse(limiter.tryAcquire(ip));

        // 模拟计数窗口已过期（61 秒前开始）：封锁期仍必须生效，
        // 回归：窗口滚动曾把 blockUntil 一并重置，导致封锁 60 秒即失效。
        java.lang.reflect.Field cacheField = LoginRateLimiter.class.getDeclaredField("cache");
        cacheField.setAccessible(true);
        java.util.concurrent.ConcurrentHashMap<?, ?> cache =
                (java.util.concurrent.ConcurrentHashMap<?, ?>) cacheField.get(limiter);
        Object window = cache.get(ip);
        java.lang.reflect.Field windowStart = window.getClass().getDeclaredField("windowStart");
        windowStart.setAccessible(true);
        windowStart.setLong(window, System.currentTimeMillis() - 61_000L);

        assertFalse(limiter.tryAcquire(ip), "封锁期内窗口重置不得解除封锁");
    }

    @Test
    void differentIpsAreIndependent() {
        LoginRateLimiter limiter = new LoginRateLimiter();
        for (int i = 0; i < 10; i++) {
            assertTrue(limiter.tryAcquire("192.168.1.1"));
        }
        // Same IP blocked
        assertFalse(limiter.tryAcquire("192.168.1.1"));
        // Different IP still allowed
        assertTrue(limiter.tryAcquire("192.168.1.2"));
    }
}
