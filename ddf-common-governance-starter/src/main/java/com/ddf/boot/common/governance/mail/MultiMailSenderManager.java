package com.ddf.boot.common.governance.mail;

import com.ddf.boot.common.governance.config.GovernanceProperties;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.mail.MailProperties;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/**
 * 多邮件发送器管理器，根据 app_source 动态创建并缓存 {@link JavaMailSenderImpl}。
 *
 * @author Snowball
 * @since 2026/12/11
 */
@Slf4j
public class MultiMailSenderManager {

    private final GovernanceProperties governanceProperties;
    private final Map<String, JavaMailSenderImpl> senderCache = new ConcurrentHashMap<>();

    /**
     * 已经告警过的 appSource，避免每次未命中都刷日志
     */
    private final Map<String, Boolean> warnedSources = new ConcurrentHashMap<>();

    public MultiMailSenderManager(GovernanceProperties governanceProperties) {
        this.governanceProperties = governanceProperties;
    }

    /**
     * 根据 appSource 获取对应的 {@link JavaMailSenderImpl}，不存在则返回 null。
     * <p>
     * 未配置时会打印一次告警日志：{@code multi-mail.sources} 的 key 含点号时必须使用中括号写法
     * （如 {@code customizer.governance.multi-mail.sources.[app.web].host}），
     * 写成普通 key 会静默绑定为空 map 且启动不报错，此时若没有日志，功能会完全失效且无任何痕迹。
     *
     * @param appSource 应用来源标识
     */
    public JavaMailSenderImpl getSender(String appSource) {
        // ConcurrentHashMap 不允许 null key，与 getFrom(null) 返回 null 的行为保持一致，这里显式判空
        if (appSource == null) {
            return null;
        }
        JavaMailSenderImpl cached = senderCache.get(appSource);
        if (cached != null) {
            return cached;
        }
        MailProperties props = governanceProperties.getMultiMail().getSources().get(appSource);
        if (props == null) {
            warnMissingSource(appSource);
            return null;
        }
        JavaMailSenderImpl sender = createSender(props);
        JavaMailSenderImpl existing = senderCache.putIfAbsent(appSource, sender);
        return existing != null ? existing : sender;
    }

    /**
     * 清除 appSource 对应的发送器缓存，下次获取时按最新配置重建。
     * 配置中心热更新（如凭据轮换）后缓存的发送器仍持有旧配置，需要调用此方法或 {@link #invalidateAll()} 使其生效。
     *
     * @param appSource 应用来源标识
     */
    public void invalidate(String appSource) {
        senderCache.remove(appSource);
        warnedSources.remove(appSource);
    }

    /**
     * 清空全部发送器缓存，下次获取时按最新配置重建。
     */
    public void invalidateAll() {
        senderCache.clear();
        warnedSources.clear();
    }

    /**
     * 获取 appSource 对应的发件人地址，即 mail.properties.from。
     *
     * @param appSource 应用来源标识
     */
    public String getFrom(String appSource) {
        if (appSource == null) {
            return null;
        }
        MailProperties props = governanceProperties.getMultiMail().getSources().get(appSource);
        if (props == null || props.getProperties() == null) {
            warnMissingSource(appSource);
            return null;
        }
        return props.getProperties().get("from");
    }

    /**
     * 未配置 appSource 时告警一次（同一 appSource 只告警一次，避免刷日志）。
     */
    private void warnMissingSource(String appSource) {
        if (warnedSources.putIfAbsent(appSource, Boolean.TRUE) == null) {
            log.warn("未找到 appSource [{}] 对应的多邮件源配置，邮件通知将被跳过。"
                            + "请检查 customizer.governance.multi-mail.sources 配置；"
                            + "key 含点号时必须使用中括号写法，如 customizer.governance.multi-mail.sources.[app.web].host",
                    appSource);
        }
    }

    private JavaMailSenderImpl createSender(MailProperties props) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(props.getHost());
        if (props.getPort() != null) {
            sender.setPort(props.getPort());
        }
        sender.setUsername(props.getUsername());
        sender.setPassword(props.getPassword());
        sender.setProtocol(props.getProtocol());
        // getDefaultEncoding 允许为 null（Spring Boot 自身也是非空才应用），为 null 时使用 JavaMailSenderImpl 的默认编码
        if (props.getDefaultEncoding() != null) {
            sender.setDefaultEncoding(props.getDefaultEncoding().name());
        }
        if (props.getProperties() != null) {
            Properties javaMailProperties = new Properties();
            javaMailProperties.putAll(props.getProperties());
            sender.setJavaMailProperties(javaMailProperties);
        }
        return sender;
    }
}
