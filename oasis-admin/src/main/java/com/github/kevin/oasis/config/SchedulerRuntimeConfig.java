package com.github.kevin.oasis.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 调度运行期配置装配
 *
 * <p>为调度平台划分三套独立的线程资源：
 * <ul>
 *   <li>schedulerTaskScheduler：所有 @Scheduled 扫描/心跳任务共享的调度线程池；</li>
 *   <li>triggerExecutor：任务触发与 HTTP 下发专用线程池，避免阻塞调度线程；</li>
 *   <li>retryExecutor：dispatch_queue 补偿重试并发处理线程池。</li>
 * </ul>
 */
@Configuration
@EnableScheduling
@EnableConfigurationProperties({SchedulerRuntimeProperties.class, JwtProperties.class, WebSecurityProperties.class, MetricsProperties.class})
public class SchedulerRuntimeConfig {

    @Bean(name = "schedulerTaskScheduler")
    public ThreadPoolTaskScheduler schedulerTaskScheduler(SchedulerRuntimeProperties properties) {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(Math.max(4, properties.getSchedulingPoolSize()));
        scheduler.setThreadNamePrefix("oasis-sched-");
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        scheduler.setAwaitTerminationSeconds(30);
        return scheduler;
    }

    @Bean(name = "triggerExecutor", destroyMethod = "shutdown")
    public ThreadPoolExecutor triggerExecutor(SchedulerRuntimeProperties properties) {
        return new ThreadPoolExecutor(
                Math.max(8, properties.getTriggerPoolSize()),
                Math.max(8, properties.getTriggerPoolSize() * 2),
                60L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(properties.getTriggerQueueCapacity()),
                namedThreadFactory("oasis-trigger-"),
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
    }

    @Bean(name = "broadcastExecutor", destroyMethod = "shutdown")
    public ThreadPoolExecutor broadcastExecutor(SchedulerRuntimeProperties properties) {
        return new ThreadPoolExecutor(
                Math.max(4, properties.getBroadcastPoolSize()),
                Math.max(8, properties.getBroadcastPoolSize() * 2),
                60L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(properties.getBroadcastQueueCapacity()),
                namedThreadFactory("oasis-broadcast-"),
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
    }

    @Bean(name = "retryExecutor", destroyMethod = "shutdown")
    public ThreadPoolExecutor retryExecutor(SchedulerRuntimeProperties properties) {
        return new ThreadPoolExecutor(
                Math.max(4, properties.getRetryPoolSize()),
                Math.max(4, properties.getRetryPoolSize() * 2),
                60L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(properties.getRetryQueueCapacity()),
                namedThreadFactory("oasis-retry-"),
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
    }

    private ThreadFactory namedThreadFactory(String prefix) {
        AtomicInteger seq = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, prefix + seq.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }
}
