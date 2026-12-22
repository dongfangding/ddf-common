package com.ddf.common.ons.controller;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link OnsConsoleController} 非 Web 环境跳过与 Web 环境装配测试。
 */
class OnsConsoleControllerTest {

    @Test
    @DisplayName("OnsConsoleController 应标注 @ConditionalOnWebApplication")
    void shouldDeclareConditionalOnWebApplication() {
        assertThat(OnsConsoleController.class.isAnnotationPresent(ConditionalOnWebApplication.class)).isTrue();
    }

    @Test
    @DisplayName("非 Web MQ 应用上下文应安全跳过 OnsConsoleController")
    void shouldSkipControllerInNonWebApplicationContext() {
        new ApplicationContextRunner()
                .withUserConfiguration(OnsConsoleController.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(OnsConsoleController.class);
                });
    }

    @Test
    @DisplayName("Web 应用上下文应正常注册 OnsConsoleController")
    void shouldRegisterControllerInWebApplicationContext() {
        new WebApplicationContextRunner()
                .withUserConfiguration(OnsConsoleController.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(OnsConsoleController.class);
                });
    }
}
