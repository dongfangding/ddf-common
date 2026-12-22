package com.ddf.boot.common.ext.sms.aliyun.config;

import com.ddf.boot.common.core.crypto.GlobalCrypto;
import com.google.common.base.Preconditions;
import lombok.AccessLevel;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * <p>阿里云sms配置属性类</p >
 *
 * @author dongfang.ding
 * @version 1.0
 * @since 2020/10/14 10:54
 */
@Data
@ConfigurationProperties(prefix = "customizer.infra.ext.sms")
public class AliYunSmsProperties implements InitializingBean {

    public static final String DEFAULT_SMS_ENDPOINT = "dysmsapi.aliyuncs.com";

    /**
     * 是否使用sms， 使用的话必须为true, 如果不使用则会跳过参数处理过程
     */
    private boolean enable;

    /**
     * 服务地址
     * https://help.aliyun.com/document_detail/101511.html?spm=a2c4g.11186623.6.614.663b2b76TIhK9Q
     */
    private String endpoint = DEFAULT_SMS_ENDPOINT;

    /**
     * 请求通信协议 http或https
     */
    private String protocol = "HTTP";

    /**
     * 是否加密accessKeyId、accessKeySecret
     * 如果加密，则使用系统自带的AES算法进行解密
     */
    private boolean secretAccessKey;

    /**
     * access_key_id
     * 必须再RAM 访问控制中创建的用户具有对应权限
     */
    @ToString.Exclude
    private volatile String accessKeyId;

    /**
     * access_key_secret
     */
    @ToString.Exclude
    private volatile String accessKeySecret;

    // todo 支持多个短信模板

    /**
     * 短信签名名称
     * 请在控制台签名管理页面签名名称一列查看。
     * 必须是已添加、并通过审核的短信签名。
     */
    private String sinaName;

    /**
     * 短信模板ID。请在控制台模板管理页面模板CODE一列查看。
     * 必须是已添加、并通过审核的短信签名；且发送国际/港澳台消息时，请使用国际/港澳台短信模版。
     */
    private String templateCode;

    /**
     * 接收上行消息, 未实现
     * https://dysms.console.aliyun.com/dysms.htm?spm=5176.broadband-accelerate-account.products-recent.ddysms.308068afopt6gX#/system/general
     *
     * @throws Exception
     */
    private String queueName;


    /**
     * 防止重复解密的内部标记（禁止 Lombok 生成 getter/setter，防止外部配置绑定绕过解密）
     */
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private transient volatile boolean decrypted;

    @Override
    public void afterPropertiesSet() throws Exception {
        if (!enable) {
            return;
        }
        Preconditions.checkArgument(!StringUtils.isAnyBlank(this.getAccessKeyId(), this.getAccessKeySecret()),
                "请检查sms配置属性");
    }

    /**
     * 当开启 {@link #secretAccessKey} 时，使用注入的 {@link GlobalCrypto} 原子且幂等解密 AK/SK。
     */
    public synchronized void decryptSecretsIfNeeded(GlobalCrypto globalCrypto) {
        if (!enable || !secretAccessKey || decrypted) {
            return;
        }
        Preconditions.checkNotNull(globalCrypto, "已开启 SMS 密钥加密，但未找到 GlobalCrypto Bean");
        String decryptedAccessKeyId = globalCrypto.aesDecryptStr(this.accessKeyId);
        String decryptedAccessKeySecret = globalCrypto.aesDecryptStr(this.accessKeySecret);
        this.accessKeyId = decryptedAccessKeyId;
        this.accessKeySecret = decryptedAccessKeySecret;
        this.decrypted = true;
    }


}
