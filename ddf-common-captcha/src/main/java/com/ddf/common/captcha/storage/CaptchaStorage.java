package com.ddf.common.captcha.storage;

/**
 * 验证码统一存储 seam（收敛一次答案缓存与二次核销凭证，生产走 Redis 适配器，单测可直接注入内存实现）。
 *
 * @author snowball
 * @version 1.0
 */
public interface CaptchaStorage {

    /**
     * 规范前缀（不含尾部冒号，避免拼接出双冒号 Key）
     */
    String CAPTCHA_KEY_PREFIX = "RUNNING:CAPTCHA";

    /**
     * 答案 Key 前缀（含尾部冒号）
     */
    String ANSWER_KEY_PREFIX = CAPTCHA_KEY_PREFIX + ":";

    /**
     * 二次校验凭证 Key 后缀
     */
    String VERIFICATION_KEY_SUFFIX = ":verification";

    /**
     * 校验是否为合法的一次验证码答案 Key（必须带规范前缀、有非空标识且不能是二次校验凭证 Key）。
     */
    static boolean isValidAnswerKey(String tokenKey) {
        if (tokenKey == null || !tokenKey.startsWith(ANSWER_KEY_PREFIX)
                || tokenKey.endsWith(VERIFICATION_KEY_SUFFIX)) {
            return false;
        }
        return !tokenKey.substring(ANSWER_KEY_PREFIX.length()).isBlank();
    }

    /**
     * 构造二次校验凭证 Key（若 uuid 已包含答案前缀则不再重复拼接）。
     */
    static String buildVerificationKey(String uuid) {
        String base = uuid.startsWith(ANSWER_KEY_PREFIX) ? uuid : ANSWER_KEY_PREFIX + uuid;
        return base + VERIFICATION_KEY_SUFFIX;
    }

    /**
     * 构造带统一前缀的验证码 Token Key。
     */
    default String buildTokenKey(String id) {
        return ANSWER_KEY_PREFIX + id;
    }

    /**
     * 写入一次校验答案。
     */
    void putAnswer(String tokenKey, String answer, long expireSeconds);

    /**
     * 读取一次校验答案。
     */
    String getAnswer(String tokenKey);

    /**
     * 删除一次校验答案（核销防重放）。
     */
    void deleteAnswer(String tokenKey);

    /**
     * 原子取出并删除一次校验答案后进行忽略大小写比对（无论成功或失败均立即核销，防重放与暴力穷举）。
     */
    boolean consumeAnswer(String tokenKey, String expectedCode);

    /**
     * 写入二次校验凭证。
     */
    void putVerification(String uuid, String verification, long expireSeconds);

    /**
     * 原子比对并删除二次校验凭证。
     */
    boolean consumeVerification(String uuid, String verification);
}
