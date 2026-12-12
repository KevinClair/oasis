package com.github.kevin.oasis.starter.autoconfigure;

import com.github.kevin.oasis.starter.client.OasisAdminClient;
import com.github.kevin.oasis.starter.server.ExecutorNettyHttpServer;
import com.github.kevin.oasis.starter.service.JobHandlerRegistry;
import com.github.kevin.oasis.starter.service.OasisExecutionService;
import com.github.kevin.oasis.starter.service.OasisLifecycleService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 自动装配回归测试：业务应用只扫描自己的包时，starter 的功能组件也必须被注册。
 * （历史缺陷：组件是 starter 包下的 @Component，未被 auto-configuration Import，
 * 导致引入依赖后 Netty 服务/注册心跳完全不工作。）
 */
class OasisSchedulerAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(OasisSchedulerAutoConfiguration.class))
            .withPropertyValues("oasis.scheduler.app-code=demo", "oasis.scheduler.app-key=key");

    @Test
    void registersAllExecutorComponents() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(JobHandlerRegistry.class);
            assertThat(context).hasSingleBean(OasisAdminClient.class);
            assertThat(context).hasSingleBean(OasisExecutionService.class);
            assertThat(context).hasSingleBean(ExecutorNettyHttpServer.class);
            assertThat(context).hasSingleBean(OasisLifecycleService.class);
        });
    }

    @Test
    void disabledSwitchSkipsComponents() {
        runner.withPropertyValues("oasis.scheduler.enabled=false").run(context -> {
            assertThat(context).doesNotHaveBean(OasisLifecycleService.class);
            assertThat(context).doesNotHaveBean(ExecutorNettyHttpServer.class);
        });
    }
}
