package com.github.kevin.oasis.starter.autoconfigure;

import com.github.kevin.oasis.starter.client.OasisAdminClient;
import com.github.kevin.oasis.starter.server.ExecutorNettyHttpServer;
import com.github.kevin.oasis.starter.service.JobHandlerRegistry;
import com.github.kevin.oasis.starter.service.OasisExecutionService;
import com.github.kevin.oasis.starter.service.OasisLifecycleService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

/**
 * Starter auto-configuration.
 * <p>
 * 功能组件位于 starter 自身包路径下，业务应用默认只扫描自己的包，
 * 因此必须在这里显式 Import，保证引入依赖即开箱即用（无需额外 @ComponentScan）。
 */
@AutoConfiguration
@EnableScheduling
@EnableConfigurationProperties(OasisSchedulerProperties.class)
@Import({JobHandlerRegistry.class, OasisAdminClient.class, OasisExecutionService.class,
        ExecutorNettyHttpServer.class, OasisLifecycleService.class})
@ConditionalOnProperty(prefix = "oasis.scheduler", name = "enabled", havingValue = "true", matchIfMissing = true)
public class OasisSchedulerAutoConfiguration {

    @Bean
    public RestTemplate oasisRestTemplate(OasisSchedulerProperties properties) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(properties.getAdmin().getConnectTimeoutMs());
        requestFactory.setReadTimeout(properties.getAdmin().getReadTimeoutMs());
        return new RestTemplate(requestFactory);
    }
}
