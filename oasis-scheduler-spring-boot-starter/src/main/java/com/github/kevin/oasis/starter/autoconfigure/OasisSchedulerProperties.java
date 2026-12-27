package com.github.kevin.oasis.starter.autoconfigure;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.List;

/**
 * Oasis scheduler starter properties.
 */
@Data
@Validated
@ConfigurationProperties(prefix = "oasis.scheduler")
public class OasisSchedulerProperties {

    private boolean enabled = true;

    @NotBlank
    private String appCode;

    @NotBlank
    private String appKey;

    private Admin admin = new Admin();

    private Server server = new Server();

    private Heartbeat heartbeat = new Heartbeat();

    private Worker worker = new Worker();

    private Callback callback = new Callback();

    private Runtime runtime = new Runtime();

    private Security security = new Security();

    private Shutdown shutdown = new Shutdown();

    @Data
    public static class Admin {
        @NotBlank
        private String baseUrl = "http://127.0.0.1:8080";

        /**
         * 备用 admin 地址列表。请求在 baseUrl + baseUrls 之间轮询故障切换，
         * 应对多 admin 部署下单节点宕机。
         */
        private List<String> baseUrls = new ArrayList<>();

        @Min(100)
        private int connectTimeoutMs = 2000;

        @Min(100)
        private int readTimeoutMs = 3000;
    }

    @Data
    public static class Server {
        @Min(1)
        private int port = 19091;

        private String contextPath = "/oasis-executor";

        /**
         * 是否校验 admin 下发请求签名
         */
        private boolean verifyInvokeSignature = true;
    }

    @Data
    public static class Heartbeat {
        @Min(500)
        private long intervalMs = 2000;
    }

    @Data
    public static class Worker {
        @Min(1)
        private int coreSize = 4;

        @Min(1)
        private int maxSize = 16;

        @Min(1)
        private int queueCapacity = 1000;
    }

    @Data
    public static class Callback {
        @Min(1)
        private int batchSize = 100;

        /**
         * 结果回调最大尝试次数（含首次）。admin 短暂不可用时避免结果丢失被误判 TIMEOUT。
         */
        @Min(1)
        private int resultMaxAttempts = 3;

        /**
         * 结果回调重试的基础退避（毫秒），按尝试次数线性递增。
         */
        @Min(0)
        private long resultRetryBackoffMs = 500;
    }

    @Data
    public static class Runtime {
        /** 执行器日志环形缓冲区容量。 */
        @Min(1)
        private int executorLogBufferSize = 1000;

        /** 增量日志定时刷新间隔（毫秒）。 */
        @Min(100)
        private long executorLogFlushIntervalMs = 5000;

        /** 积攒多少条日志触发一次增量刷新。 */
        @Min(1)
        private int executorLogFlushBatch = 100;
    }

    @Data
    public static class Security {
        private String signAlgorithm = "HMAC-SHA256";

        @Min(0)
        private long clockSkewMs = 30000;

        @Min(1)
        private long nonceExpireMs = 120000;

        @Min(100)
        private int nonceMaxSize = 20000;
    }

    @Data
    public static class Shutdown {
        /**
         * 优雅停机时等待工作线程与回调线程完成的最长秒数
         */
        @Min(0)
        private int awaitTerminationSeconds = 30;
    }
}
