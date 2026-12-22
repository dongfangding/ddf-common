package com.ddf.common.ids.service.service;

import com.ddf.common.ids.service.model.common.Result;
import com.ddf.common.ids.service.model.common.ResultList;

/**
 * ID 生成器顶层策略接口。
 *
 * @author dongfang.ding
 * @since 2021/7/20 15:54
 **/
public interface IDGen {

    /**
     * 获取单个 ID（雪花实现忽略 key）。
     */
    default Result get(String key) {
        return null;
    }

    /**
     * 批量获取 ID。
     */
    default ResultList list(String key, int number) {
        return null;
    }

    /**
     * 初始化发号器（由 Spring 生命周期或测试显式调用，不在构造器内隐式执行外部 IO）。
     */
    boolean init();

    /**
     * 是否基于业务 key 生成 ID（号段等 key-based 实现为 true；雪花等 keyless 实现为 false）。
     */
    default boolean supportsKey() {
        return true;
    }

    /**
     * 是否支持指定业务 key 的发号请求；{@link IdGenRegistry} 据此做显式路由而不依赖异常短路。
     */
    default boolean supports(String key) {
        return supportsKey();
    }
}
