package com.ddf.boot.common.governance.config;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.autoconfigure.mail.MailProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Governance starter properties.
 *
 * @author dongfang.ding
 * @since 2026/3/11
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "customizer.governance")
public class GovernanceProperties {

    private final Mail mail = new Mail();

    private final Observability observability = new Observability();

    private final MultiMail multiMail = new MultiMail();


    @Getter
    @Setter
    public static class Mail {

        /**
         * Global governance mail switch.
         * <p>Default true means "allow auto configuration when the underlying
         * mail beans exist", not "force mail to start without config".
         */
        private boolean enabled = true;
    }


    /**
     * 多邮件源配置：按 app_source 维度维护独立的邮件账号，运行时按需创建并缓存对应的发送器。
     */
    @Getter
    @Setter
    public static class MultiMail {

        /**
         * 多邮件源开关，默认关闭；启用后需配置 sources
         */
        private boolean enabled = false;

        /**
         * 多邮件源配置，key 为 app_source，value 为对应的邮件属性。
         * <p>绑定前缀为 {@code customizer.governance.multi-mail.sources}；Spring Boot 绑定含点号等特殊字符的 key
         * 时必须使用中括号写法，例如 {@code customizer.governance.multi-mail.sources.[app.web].host}，
         * 否则该 key 会静默绑定为空，{@code sources} 表现为空 map 且启动不报错。
         */
        private Map<String, MailProperties> sources = new HashMap<>();
    }


    @Getter
    @Setter
    public static class Observability {

        /**
         * Global governance observability switch.
         */
        private boolean enabled = true;

        /**
         * Thread pool metrics binding configuration.
         */
        private final ThreadPool threadPool = new ThreadPool();
    }


    @Getter
    @Setter
    public static class ThreadPool {

        /**
         * Enable governance thread pool metrics auto binding.
         */
        private boolean enabled = true;

        /**
         * When true, bind all supported thread pool beans regardless of patterns.
         */
        private boolean scanAll = false;

        /**
         * Micrometer meter name prefix used for executor metrics.
         */
        private String metricName = "custom.thread.pool";

        /**
         * Bean name include patterns. Supports Spring simple wildcard matching.
         */
        private List<String> includeBeanNamePatterns = new ArrayList<>(
                List.of("*Executor", "*executor", "*Executors", "*executors", "*Pool", "*pool", "*Scheduler",
                        "*scheduler"));

        /**
         * Bean name exclude patterns. Supports Spring simple wildcard matching.
         */
        private List<String> excludeBeanNamePatterns = new ArrayList<>();
    }
}
