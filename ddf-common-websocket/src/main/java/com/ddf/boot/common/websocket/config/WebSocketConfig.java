package com.ddf.boot.common.websocket.config;

import cn.hutool.core.collection.CollUtil;
import com.ddf.boot.common.api.util.DateUtils;
import com.ddf.boot.common.lock.DistributedLock;
import com.ddf.boot.common.websocket.handler.CustomizeHandshakeHandler;
import com.ddf.boot.common.websocket.handler.DefaultWebSocketHandler;
import com.ddf.boot.common.websocket.handler.HandlerMessageService;
import com.ddf.boot.common.websocket.handler.impl.HandlerMessageServiceImpl;
import com.ddf.boot.common.websocket.helper.CmdDispatcher;
import com.ddf.boot.common.websocket.helper.PendingRequestTracker;
import com.ddf.boot.common.websocket.helper.WsSessionRegistry;
import com.ddf.boot.common.websocket.interceptor.DefaultHandshakeInterceptor;
import com.ddf.boot.common.websocket.interceptor.EncryptProcessor;
import com.ddf.boot.common.websocket.interceptor.HandshakeAuth;
import com.ddf.boot.common.websocket.interceptor.RSAEncryptProcessor;
import com.ddf.boot.common.websocket.interceptor.WsMessageFilter;
import com.ddf.boot.common.websocket.listeners.RedirectCmdListener;
import com.ddf.boot.common.websocket.listeners.RemoveOfflineKeyListener;
import com.ddf.boot.common.websocket.listeners.ServerNodeOfflineListener;
import com.ddf.boot.common.websocket.listeners.WebSocketHandlerListener;
import com.ddf.boot.common.websocket.properties.WebSocketProperties;
import com.ddf.boot.common.websocket.service.ChannelTransferService;
import com.ddf.boot.common.websocket.service.CmdStrategy;
import com.ddf.boot.common.websocket.service.WsMessageService;
import com.ddf.boot.common.websocket.service.impl.ChannelTransferServiceImpl;
import com.ddf.boot.common.websocket.service.impl.WsMessageServiceImpl;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.lang.Nullable;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistration;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.socket.server.standard.ServerEndpointExporter;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

/**
 * ws的配置类
 *
 * @author dongfang.ding
 * @since 2019/8/20 11:43
 */
@Slf4j
@AutoConfiguration
@EnableWebSocket
@EnableConfigurationProperties(WebSocketProperties.class)
@Import(WebsocketThreadConfig.class)
public class WebSocketConfig implements WebSocketConfigurer {

    private static final String PREFERRED_DISTRIBUTED_LOCK_BEAN = "zookeeperDistributedLock";

    private final WebSocketProperties webSocketProperties;
    private final ObjectProvider<HandshakeAuth> handshakeAuthProvider;
    private final ObjectProvider<HandlerMessageService> handlerMessageServiceProvider;
    private final ObjectProvider<WebSocketHandlerListener> webSocketHandlerListenerProvider;
    private final ObjectProvider<WsSessionRegistry> sessionRegistryProvider;

    public WebSocketConfig(WebSocketProperties webSocketProperties,
            ObjectProvider<HandshakeAuth> handshakeAuthProvider,
            ObjectProvider<HandlerMessageService> handlerMessageServiceProvider,
            ObjectProvider<WebSocketHandlerListener> webSocketHandlerListenerProvider,
            ObjectProvider<WsSessionRegistry> sessionRegistryProvider) {
        this.webSocketProperties = webSocketProperties;
        this.handshakeAuthProvider = handshakeAuthProvider;
        this.handlerMessageServiceProvider = handlerMessageServiceProvider;
        this.webSocketHandlerListenerProvider = webSocketHandlerListenerProvider;
        this.sessionRegistryProvider = sessionRegistryProvider;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        WsSessionRegistry sessionRegistry = sessionRegistryProvider.getObject();
        WebSocketHandlerRegistration registration = registry.addHandler(
                        new DefaultWebSocketHandler(handlerMessageServiceProvider.getIfAvailable(),
                                webSocketHandlerListenerProvider.getIfAvailable(), sessionRegistry),
                        webSocketProperties.getEndPoint())
                .setHandshakeHandler(new CustomizeHandshakeHandler())
                .setAllowedOrigins("*");
        if (CollUtil.isNotEmpty(webSocketProperties.getHandshakeInterceptors())) {
            registration.addInterceptors(
                    webSocketProperties.getHandshakeInterceptors().toArray(new HandshakeInterceptor[0]));
        } else {
            List<HandshakeAuth> handshakeAuthList = handshakeAuthProvider.orderedStream().toList();
            registration.addInterceptors(new DefaultHandshakeInterceptor(webSocketProperties, handshakeAuthList,
                    sessionRegistry, DateUtils.CLOCK));
        }
    }

    @Bean
    @ConditionalOnMissingBean
    public ServletServerContainerFactoryBean createWebSocketContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(webSocketProperties.getMaxTextMessageBufferSize());
        container.setMaxBinaryMessageBufferSize(webSocketProperties.getMaxBinaryMessageBufferSize());
        container.setMaxSessionIdleTimeout(webSocketProperties.getMaxSessionIdleTimeout());
        return container;
    }

    @Bean
    @ConditionalOnMissingBean
    public ServerEndpointExporter serverEndpointExporter() {
        return new ServerEndpointExporter();
    }

    /**
     * 显式注册 {@code RSAEncryptProcessor}（与 {@link WebSocketProperties#getSecretBeanName()} 默认值一致）并保留 {@code rsaEncryptProcessor} 别名
     */
    @Bean({"RSAEncryptProcessor", "rsaEncryptProcessor"})
    @ConditionalOnMissingBean
    public RSAEncryptProcessor rsaEncryptProcessor(WebSocketProperties webSocketProperties) {
        return new RSAEncryptProcessor(webSocketProperties);
    }

    @Bean
    @ConditionalOnMissingBean
    public WsSessionRegistry wsSessionRegistry(WebSocketProperties webSocketProperties,
            Environment environment, StringRedisTemplate stringRedisTemplate,
            Map<String, EncryptProcessor> encryptProcessors, ListableBeanFactory beanFactory,
            Map<String, DistributedLock> distributedLockMap) {
        return new WsSessionRegistry(webSocketProperties, environment, stringRedisTemplate,
                expandEncryptProcessorAliases(encryptProcessors, beanFactory),
                resolveDistributedLock(distributedLockMap), DateUtils.CLOCK);
    }

    static Map<String, EncryptProcessor> expandEncryptProcessorAliases(
            Map<String, EncryptProcessor> encryptProcessors, @Nullable ListableBeanFactory beanFactory) {
        if (encryptProcessors == null || encryptProcessors.isEmpty()) {
            return Map.of();
        }
        Map<String, EncryptProcessor> expanded = new LinkedHashMap<>(encryptProcessors);
        if (beanFactory != null) {
            for (Map.Entry<String, EncryptProcessor> entry : encryptProcessors.entrySet()) {
                String beanName = entry.getKey();
                EncryptProcessor processor = entry.getValue();
                if (beanName == null || processor == null) {
                    continue;
                }
                for (String alias : beanFactory.getAliases(beanName)) {
                    expanded.putIfAbsent(alias, processor);
                }
            }
        }
        return Collections.unmodifiableMap(expanded);
    }

    static DistributedLock resolveDistributedLock(Map<String, DistributedLock> distributedLockMap) {
        if (distributedLockMap == null || distributedLockMap.isEmpty()) {
            return null;
        }
        DistributedLock preferred = distributedLockMap.get(PREFERRED_DISTRIBUTED_LOCK_BEAN);
        if (preferred != null) {
            return preferred;
        }
        return distributedLockMap.entrySet().stream()
                .filter(entry -> entry.getKey() != null && entry.getValue() != null)
                .min(Map.Entry.comparingByKey())
                .map(Map.Entry::getValue)
                .orElse(null);
    }

    @Bean
    @ConditionalOnMissingBean
    public PendingRequestTracker pendingRequestTracker(WebSocketProperties webSocketProperties) {
        return new PendingRequestTracker(webSocketProperties);
    }

    @Bean
    @ConditionalOnMissingBean
    public ChannelTransferService channelTransferService() {
        return new ChannelTransferServiceImpl();
    }

    @Bean
    @ConditionalOnMissingBean
    public CmdDispatcher cmdDispatcher(Map<String, CmdStrategy> cmdStrategies,
            ChannelTransferService channelTransferService, WsSessionRegistry wsSessionRegistry,
            PendingRequestTracker pendingRequestTracker,
            ObjectProvider<PlatformTransactionManager> transactionManagerProvider) {
        PlatformTransactionManager transactionManager = transactionManagerProvider.getIfUnique();
        if (transactionManager == null && transactionManagerProvider.stream().findAny().isPresent()) {
            log.warn("检测到多个非 @Primary 的 PlatformTransactionManager，CmdDispatcher 将降级为不包裹全局事务");
        }
        return new CmdDispatcher(cmdStrategies, channelTransferService, wsSessionRegistry, pendingRequestTracker,
                transactionManager);
    }

    @Bean
    @ConditionalOnMissingBean
    public HandlerMessageService handlerMessageService(
            @Qualifier("handlerMessagePool") ThreadPoolTaskExecutor handlerMessagePool,
            ChannelTransferService channelTransferService, WsSessionRegistry wsSessionRegistry,
            CmdDispatcher cmdDispatcher) {
        return new HandlerMessageServiceImpl(handlerMessagePool, channelTransferService, webSocketProperties,
                wsSessionRegistry, cmdDispatcher);
    }

    @Bean
    @ConditionalOnMissingBean
    public WsMessageService wsMessageService(StringRedisTemplate stringRedisTemplate,
            Environment environment, @Qualifier("batchCmdExecutor") ThreadPoolTaskExecutor batchCmdExecutor,
            ChannelTransferService channelTransferService, List<WsMessageFilter> wsMessageFilters,
            WsSessionRegistry wsSessionRegistry, PendingRequestTracker pendingRequestTracker) {
        return new WsMessageServiceImpl(Optional.of(channelTransferService), stringRedisTemplate, environment,
                batchCmdExecutor, wsMessageFilters, wsSessionRegistry, pendingRequestTracker);
    }

    @Bean
    @ConditionalOnMissingBean
    public RedirectCmdListener redirectCmdListener(WsMessageService wsMessageService,
            PendingRequestTracker pendingRequestTracker,
            @Qualifier("batchCmdExecutor") ThreadPoolTaskExecutor batchCmdExecutor) {
        return new RedirectCmdListener(wsMessageService, pendingRequestTracker, batchCmdExecutor);
    }

    @Bean
    @ConditionalOnMissingBean
    public RemoveOfflineKeyListener removeOfflineKeyListener(WsSessionRegistry wsSessionRegistry,
            Environment environment) {
        return new RemoveOfflineKeyListener(wsSessionRegistry, environment);
    }

    @Bean
    @ConditionalOnMissingBean
    public ServerNodeOfflineListener serverNodeOfflineListener(RemoveOfflineKeyListener removeOfflineKeyListener) {
        return new ServerNodeOfflineListener(removeOfflineKeyListener);
    }
}
