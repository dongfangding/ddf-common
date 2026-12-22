package com.ddf.boot.common.websocket.config;

import com.ddf.boot.common.lock.DistributedLock;
import com.ddf.boot.common.websocket.handler.HandlerMessageService;
import com.ddf.boot.common.websocket.handler.impl.HandlerMessageServiceImpl;
import com.ddf.boot.common.websocket.helper.CmdDispatcher;
import com.ddf.boot.common.websocket.helper.PendingRequestTracker;
import com.ddf.boot.common.websocket.helper.WsSessionRegistry;
import com.ddf.boot.common.websocket.interceptor.EncryptProcessor;
import com.ddf.boot.common.websocket.interceptor.HandshakeAuth;
import com.ddf.boot.common.websocket.interceptor.RSAEncryptProcessor;
import com.ddf.boot.common.websocket.listeners.RedirectCmdListener;
import com.ddf.boot.common.websocket.listeners.RemoveOfflineKeyListener;
import com.ddf.boot.common.websocket.listeners.ServerNodeOfflineListener;
import com.ddf.boot.common.websocket.properties.WebSocketProperties;
import com.ddf.boot.common.websocket.service.ChannelTransferService;
import com.ddf.boot.common.websocket.service.WsMessageService;
import com.ddf.boot.common.websocket.service.impl.ChannelTransferServiceImpl;
import com.ddf.boot.common.websocket.service.impl.WsMessageServiceImpl;
import jakarta.websocket.server.ServerContainer;
import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * WebSocket 自动配置结构测试
 *
 * @author Codex
 * @since 2026/03/13
 */
class WebSocketConfigStructureTest {

    private WebApplicationContextRunner newWebSocketContextRunner() {
        return new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(WebSocketConfig.class))
                .withInitializer(context -> {
                    if (context.getServletContext() != null) {
                        context.getServletContext().setAttribute("jakarta.websocket.server.ServerContainer",
                                mock(ServerContainer.class));
                    }
                })
                .withUserConfiguration(MockRedisConfig.class);
    }

    @Test
    @DisplayName("WebSocketConfig 不再使用 ComponentScan 与 MapperScan")
    void shouldNotUseComponentScanOrMapperScan() {
        assertFalse(WebSocketConfig.class.isAnnotationPresent(ComponentScan.class));
        for (Annotation annotation : WebSocketConfig.class.getAnnotations()) {
            assertThat(annotation.annotationType().getName()).doesNotContain("MapperScan");
        }
    }

    @Test
    @DisplayName("无 MyBatis 依赖时 WebSocketConfig 应可完整自动装配且不注册无用线程池")
    void shouldLoadAutoConfigurationCleanlyWithoutMyBatisOnClasspath() {
        newWebSocketContextRunner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(WsSessionRegistry.class);
            assertThat(context).hasSingleBean(PendingRequestTracker.class);
            assertThat(context).hasSingleBean(CmdDispatcher.class);
            assertThat(context).hasSingleBean(ChannelTransferService.class);
            assertThat(context).hasSingleBean(HandlerMessageService.class);
            assertThat(context).hasSingleBean(WsMessageService.class);
            assertThat(context).hasSingleBean(RedirectCmdListener.class);
            assertThat(context).hasSingleBean(RemoveOfflineKeyListener.class);
            assertThat(context).hasSingleBean(ServerNodeOfflineListener.class);
            assertThat(context).hasSingleBean(RSAEncryptProcessor.class);
            assertThat(context.containsBean("deviceCmdRunningStatePersistencePool")).isFalse();
        });
    }

    @Test
    @DisplayName("secretBeanName 配置 RSAEncryptProcessor 与 rsaEncryptProcessor 别名均应在运行期正确解析")
    void shouldResolveBothPrimaryNameAndAliasForRsaEncryptProcessor() {
        newWebSocketContextRunner()
                .withPropertyValues("customize.websocket.properties.secret-bean-name=RSAEncryptProcessor")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    WsSessionRegistry registry = context.getBean(WsSessionRegistry.class);
                    RSAEncryptProcessor expected = context.getBean(RSAEncryptProcessor.class);
                    assertSame(expected, registry.resolveEncryptProcessor());
                });

        newWebSocketContextRunner()
                .withPropertyValues("customize.websocket.properties.secret-bean-name=rsaEncryptProcessor")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    WsSessionRegistry registry = context.getBean(WsSessionRegistry.class);
                    RSAEncryptProcessor expected = context.getBean(RSAEncryptProcessor.class);
                    assertSame(expected, registry.resolveEncryptProcessor());
                });
    }

    @Test
    @DisplayName("用户自定义 ChannelTransferService 与 HandlerMessageService 时默认 Bean 应通过 ConditionalOnMissingBean 退让")
    void shouldBackOffDefaultChannelTransferAndHandlerMessageServicesWhenCustomBeansPresent() {
        newWebSocketContextRunner()
                .withUserConfiguration(CustomServiceOverrideConfig.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ChannelTransferService.class);
                    assertThat(context).hasSingleBean(HandlerMessageService.class);
                    assertSame(context.getBean("customChannelTransferService"),
                            context.getBean(ChannelTransferService.class));
                    assertSame(context.getBean("customHandlerMessageService"),
                            context.getBean(HandlerMessageService.class));
                });
    }

    @Test
    @DisplayName("存在 @Primary ThreadPoolTaskExecutor 时不应劫持 handlerMessagePool 与 batchCmdExecutor")
    void shouldNotBeHijackedByPrimaryThreadPoolTaskExecutor() {
        newWebSocketContextRunner()
                .withUserConfiguration(PrimaryThreadPoolConfig.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    ThreadPoolTaskExecutor primaryPool = context.getBean("primaryCustomExecutor",
                            ThreadPoolTaskExecutor.class);
                    ThreadPoolTaskExecutor handlerMessagePool = context.getBean("handlerMessagePool",
                            ThreadPoolTaskExecutor.class);
                    ThreadPoolTaskExecutor batchCmdExecutor = context.getBean("batchCmdExecutor",
                            ThreadPoolTaskExecutor.class);

                    HandlerMessageServiceImpl handlerService = (HandlerMessageServiceImpl) context.getBean(
                            HandlerMessageService.class);
                    WsMessageServiceImpl wsMessageService = (WsMessageServiceImpl) context.getBean(
                            WsMessageService.class);
                    RedirectCmdListener redirectCmdListener = context.getBean(RedirectCmdListener.class);

                    assertSame(handlerMessagePool, extractField(handlerService, "handlerMessagePool"));
                    assertSame(batchCmdExecutor, extractField(wsMessageService, "batchCmdExecutor"));
                    assertSame(batchCmdExecutor, extractField(redirectCmdListener, "redirectExecutor"));
                    assertThat(extractField(handlerService, "handlerMessagePool")).isNotSameAs(primaryPool);
                    assertThat(extractField(wsMessageService, "batchCmdExecutor")).isNotSameAs(primaryPool);
                    assertThat(extractField(redirectCmdListener, "redirectExecutor")).isNotSameAs(primaryPool);
                });
    }

    @Test
    @DisplayName("expandEncryptProcessorAliases 应保留主名优先级并展开别名")
    void shouldPreservePrimaryBeanNamePrecedenceWhenExpandingAliases() {
        EncryptProcessor primary = new EncryptProcessor() {
        };
        EncryptProcessor other = new EncryptProcessor() {
        };
        ListableBeanFactory beanFactory = mock(ListableBeanFactory.class);
        when(beanFactory.getAliases("primaryName")).thenReturn(new String[] {"sharedAlias"});
        when(beanFactory.getAliases("otherBean")).thenReturn(new String[] {"primaryName", "otherAlias"});

        Map<String, EncryptProcessor> input = new LinkedHashMap<>();
        input.put("primaryName", primary);
        input.put("otherBean", other);

        Map<String, EncryptProcessor> expanded = WebSocketConfig.expandEncryptProcessorAliases(input, beanFactory);
        assertSame(primary, expanded.get("primaryName"));
        assertSame(primary, expanded.get("sharedAlias"));
        assertSame(other, expanded.get("otherBean"));
        assertSame(other, expanded.get("otherAlias"));
    }

    @Test
    @DisplayName("websocket 具体类不再依赖 stereotype 扫描注册")
    void shouldNotUseStereotypeAnnotations() {
        assertNotAnnotatedWith(WebSocketProperties.class, Component.class);
        assertNotAnnotatedWith(RSAEncryptProcessor.class, Component.class);
        assertNotAnnotatedWith(WsSessionRegistry.class, Component.class);
        assertNotAnnotatedWith(PendingRequestTracker.class, Component.class);
        assertNotAnnotatedWith(CmdDispatcher.class, Component.class);
        assertNotAnnotatedWith(RedirectCmdListener.class, Component.class);
        assertNotAnnotatedWith(RemoveOfflineKeyListener.class, Component.class);
        assertNotAnnotatedWith(ServerNodeOfflineListener.class, Component.class);
        assertNotAnnotatedWith(ChannelTransferServiceImpl.class, Service.class);
        assertNotAnnotatedWith(HandlerMessageServiceImpl.class, Service.class);
        assertNotAnnotatedWith(WsMessageServiceImpl.class, Service.class);
    }

    @Test
    @DisplayName("WebSocketConfig 构造函数应通过 ObjectProvider 延迟注入 HandshakeAuth")
    void shouldUseObjectProviderForHandshakeAuthInConstructor() {
        Constructor<?> constructor = WebSocketConfig.class.getDeclaredConstructors()[0];
        ParameterizedType paramType = (ParameterizedType) constructor.getGenericParameterTypes()[1];
        assertEquals(ObjectProvider.class, paramType.getRawType());
        assertEquals(HandshakeAuth.class, paramType.getActualTypeArguments()[0]);
    }

    @Test
    @DisplayName("双 DistributedLock 共存时应优先选用 zookeeperDistributedLock 且不抛歧义异常")
    void shouldPreferZookeeperDistributedLockWhenMultipleLocksExist() throws Exception {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                DualLockTestConfig.class)) {
            WsSessionRegistry registry = context.getBean(WsSessionRegistry.class);
            DistributedLock zkLock = context.getBean("zookeeperDistributedLock", DistributedLock.class);
            assertSame(zkLock, extractDistributedLock(registry));
        }
    }

    @Test
    @DisplayName("无 zookeeperDistributedLock 时按 key 排序稳定选择首个锁，无锁时返回 null")
    void shouldResolveDistributedLockDeterministically() {
        DistributedLock lockB = mock(DistributedLock.class);
        DistributedLock lockA = mock(DistributedLock.class);
        Map<String, DistributedLock> map = new LinkedHashMap<>();
        map.put("zLock", lockB);
        map.put("aLock", lockA);

        assertSame(lockA, WebSocketConfig.resolveDistributedLock(map));
        assertNull(WebSocketConfig.resolveDistributedLock(Map.of()));
        assertNull(WebSocketConfig.resolveDistributedLock(null));
    }

    @Test
    @DisplayName("无 DistributedLock Bean 时容器装配 WsSessionRegistry 应正常成功")
    void shouldCreateWsSessionRegistryWithoutDistributedLockBean() throws Exception {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                NoLockTestConfig.class)) {
            WsSessionRegistry registry = context.getBean(WsSessionRegistry.class);
            assertNull(extractDistributedLock(registry));
        }
    }

    @Test
    @DisplayName("RSAEncryptProcessor Bean 应同时注册 RSAEncryptProcessor 主名与 rsaEncryptProcessor 别名")
    void shouldExposeRsaEncryptProcessorWithLegacyAlias() throws Exception {
        Method method = WebSocketConfig.class.getMethod("rsaEncryptProcessor", WebSocketProperties.class);
        Bean beanAnnotation = method.getAnnotation(Bean.class);
        assertNotNull(beanAnnotation);
        assertArrayEquals(new String[] {"RSAEncryptProcessor", "rsaEncryptProcessor"}, beanAnnotation.value());
    }

    @Test
    @DisplayName("多个非 Primary 事务管理器共存时 CmdDispatcher 应降级为无全局事务且不抛歧义异常")
    void shouldFallbackToNoTransactionWhenMultipleNonPrimaryTransactionManagersExist() throws Exception {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                DualNonPrimaryTxTestConfig.class)) {
            CmdDispatcher dispatcher = context.getBean(CmdDispatcher.class);
            assertNull(extractTransactionTemplate(dispatcher));
        }
    }

    @Test
    @DisplayName("多事务管理器中存在 Primary 时 CmdDispatcher 应选用 Primary 事务管理器")
    void shouldSelectPrimaryTransactionManagerWhenPresent() throws Exception {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                PrimaryTxTestConfig.class)) {
            CmdDispatcher dispatcher = context.getBean(CmdDispatcher.class);
            PlatformTransactionManager primary = context.getBean("primaryTxManager", PlatformTransactionManager.class);
            TransactionTemplate template = extractTransactionTemplate(dispatcher);
            assertNotNull(template);
            assertSame(primary, template.getTransactionManager());
        }
    }

    private Object extractField(Object target, String fieldName) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        return field.get(target);
    }

    private DistributedLock extractDistributedLock(WsSessionRegistry registry) throws Exception {
        return (DistributedLock) extractField(registry, "distributedLock");
    }

    private TransactionTemplate extractTransactionTemplate(CmdDispatcher dispatcher) throws Exception {
        return (TransactionTemplate) extractField(dispatcher, "transactionTemplate");
    }

    private void assertNotAnnotatedWith(Class<?> type, Class<? extends Annotation> annotationType) {
        assertFalse(type.isAnnotationPresent(annotationType),
                () -> type.getName() + " 不应继续使用 @" + annotationType.getSimpleName());
    }

    @Configuration
    static class MockRedisConfig {
        @Bean
        @SuppressWarnings("unchecked")
        StringRedisTemplate stringRedisTemplate() {
            StringRedisTemplate template = mock(StringRedisTemplate.class);
            HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
            Cursor<Map.Entry<Object, Object>> emptyCursor = mock(Cursor.class);
            when(emptyCursor.hasNext()).thenReturn(false);
            when(hashOps.scan(any(), any(ScanOptions.class))).thenReturn(emptyCursor);
            when(template.opsForHash()).thenReturn(hashOps);
            return template;
        }
    }

    @Configuration
    static class CustomServiceOverrideConfig {
        @Bean("customChannelTransferService")
        ChannelTransferService customChannelTransferService() {
            return mock(ChannelTransferService.class);
        }

        @Bean("customHandlerMessageService")
        HandlerMessageService customHandlerMessageService() {
            return mock(HandlerMessageService.class);
        }
    }

    @Configuration
    static class PrimaryThreadPoolConfig {
        @Bean("primaryCustomExecutor")
        @Primary
        ThreadPoolTaskExecutor primaryCustomExecutor() {
            return new ThreadPoolTaskExecutor();
        }
    }

    @Configuration
    static class BaseRegistryTestConfig {
        @Bean
        WebSocketProperties webSocketProperties() {
            return new WebSocketProperties();
        }

        @Bean
        StringRedisTemplate stringRedisTemplate() {
            return mock(StringRedisTemplate.class);
        }

        @Bean
        WsSessionRegistry wsSessionRegistry(WebSocketProperties webSocketProperties, Environment environment,
                StringRedisTemplate stringRedisTemplate, ListableBeanFactory beanFactory,
                Map<String, DistributedLock> distributedLockMap) {
            return new WebSocketConfig(webSocketProperties, null, null, null, null)
                    .wsSessionRegistry(webSocketProperties, environment, stringRedisTemplate, Collections.emptyMap(),
                            beanFactory, distributedLockMap);
        }
    }

    @Configuration
    static class DualLockTestConfig extends BaseRegistryTestConfig {
        @Bean("redisDistributedLock")
        DistributedLock redisDistributedLock() {
            return mock(DistributedLock.class);
        }

        @Bean("zookeeperDistributedLock")
        DistributedLock zookeeperDistributedLock() {
            return mock(DistributedLock.class);
        }
    }

    @Configuration
    static class NoLockTestConfig extends BaseRegistryTestConfig {
    }

    @Configuration
    static class BaseCmdDispatcherTestConfig extends BaseRegistryTestConfig {
        @Bean
        CmdDispatcher cmdDispatcher(WebSocketProperties webSocketProperties, WsSessionRegistry wsSessionRegistry,
                ObjectProvider<PlatformTransactionManager> txManagerProvider) {
            return new WebSocketConfig(webSocketProperties, null, null, null, null)
                    .cmdDispatcher(Map.of(), mock(ChannelTransferService.class), wsSessionRegistry,
                            new PendingRequestTracker(webSocketProperties), txManagerProvider);
        }
    }

    @Configuration
    static class DualNonPrimaryTxTestConfig extends BaseCmdDispatcherTestConfig {
        @Bean("txManagerA")
        PlatformTransactionManager txManagerA() {
            return mock(PlatformTransactionManager.class);
        }

        @Bean("txManagerB")
        PlatformTransactionManager txManagerB() {
            return mock(PlatformTransactionManager.class);
        }
    }

    @Configuration
    static class PrimaryTxTestConfig extends BaseCmdDispatcherTestConfig {
        @Bean("primaryTxManager")
        @Primary
        PlatformTransactionManager primaryTxManager() {
            return mock(PlatformTransactionManager.class);
        }

        @Bean("secondaryTxManager")
        PlatformTransactionManager secondaryTxManager() {
            return mock(PlatformTransactionManager.class);
        }
    }
}
