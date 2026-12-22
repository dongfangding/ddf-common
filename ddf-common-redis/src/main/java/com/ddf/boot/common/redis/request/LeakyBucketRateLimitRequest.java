package com.ddf.boot.common.redis.request;

import lombok.AllArgsConstructor;
import lombok.Data;
import org.apache.commons.lang3.StringUtils;

/**
 * 基于漏桶算法的分布式限流参数$
 *
 * @author dongfang.ding
 * @since 2020/12/18 0018 23:03
 */
@Data
@AllArgsConstructor
public class LeakyBucketRateLimitRequest {

    /**
     * 锁的key
     */
    private String key;

    /**
     * 速率
     */
    private long rate;

    /**
     * 恢复速率的单位时间，单位为秒
     */
    private long rateIntervalSeconds;

    /**
     * 本次请求要获取的令牌数量
     */
    private long permits;


    /**
     * 获取Builder， 主要是因为可能会对属性做一些判断修改，所以自己写了构建器，方便改写
     */
    public static LeakyBucketRateLimitRequestBuilder builder() {
        return new LeakyBucketRateLimitRequestBuilder();
    }

    public static class LeakyBucketRateLimitRequestBuilder {

        /**
         * 前缀
         */
        public static final String KEY_PREFIX = "rate_limit:";

        /**
         * 锁的key
         */
        private String key;

        /**
         * 速率
         */
        private long rate;

        /**
         * 恢复速率的单位时间，单位为秒, 默认为1秒
         */
        private long rateIntervalSeconds = 1;

        /**
         * 本次请求要获取的令牌数量, 默认为1
         */
        private long permits = 1;

        /**
         * 是否忽略使用前缀
         */
        private boolean ignorePrefix;

        public LeakyBucketRateLimitRequestBuilder key(String key) {
            this.key = key;
            return this;
        }

        /**
         * @param rate 参数
         */
        public LeakyBucketRateLimitRequestBuilder rate(long rate) {
            this.rate = rate;
            return this;
        }

        /**
         * @param rateIntervalSeconds 参数
         */
        public LeakyBucketRateLimitRequestBuilder rateIntervalSeconds(long rateIntervalSeconds) {
            this.rateIntervalSeconds = rateIntervalSeconds;
            return this;
        }

        /**
         * @param permits 参数
         */
        public LeakyBucketRateLimitRequestBuilder permits(long permits) {
            this.permits = permits;
            return this;
        }

        /**
         * @param ignorePrefix 参数
         */
        public LeakyBucketRateLimitRequestBuilder ignorePrefix(boolean ignorePrefix) {
            this.ignorePrefix = ignorePrefix;
            return this;
        }

        public LeakyBucketRateLimitRequest build() {
            String key = (ignorePrefix || StringUtils.isBlank(this.key)) ? this.key : KEY_PREFIX + this.key;
            return new LeakyBucketRateLimitRequest(key, rate, rateIntervalSeconds, permits);
        }
    }
}
