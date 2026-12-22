package com.ddf.boot.common.alarm.dispatcher;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import lombok.Value;

/**
 * 单次告警同步分发的执行结果摘要，便于调用方与单元测试直接断言渠道投递状态。
 *
 * @author snowball
 * @version 1.0
 */
@Value
public class AlarmDispatchResult {

    /**
     * 是否因命中静默窗口而被抑制
     */
    boolean silenced;

    /**
     * 投递成功的渠道标识列表
     */
    List<String> succeededChannels;

    /**
     * 投递失败的渠道标识及对应异常
     */
    Map<String, Throwable> failedChannels;

    /**
     * 构造因命中静默窗口而被抑制的分发结果。
     *
     * @return 静默结果摘要
     */
    public static AlarmDispatchResult silencedResult() {
        return new AlarmDispatchResult(true, Collections.emptyList(), Collections.emptyMap());
    }

    /**
     * 构造未触发任何渠道投递（消息为空或无启用渠道）的跳过结果。
     *
     * @return 跳过结果摘要
     */
    public static AlarmDispatchResult skipped() {
        return new AlarmDispatchResult(false, Collections.emptyList(), Collections.emptyMap());
    }

    /**
     * 判断本次分发是否存在至少一个失败渠道。
     *
     * @return 存在失败渠道返回 {@code true}
     */
    public boolean hasFailures() {
        return failedChannels != null && !failedChannels.isEmpty();
    }
}
