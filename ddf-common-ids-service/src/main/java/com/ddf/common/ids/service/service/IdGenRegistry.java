package com.ddf.common.ids.service.service;

import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.common.ids.service.exception.IdsErrorCodeEnum;
import com.ddf.common.ids.service.model.common.Result;
import com.ddf.common.ids.service.model.common.ResultList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 按业务 key 分发的发号器注册表：按 {@link IDGen#supports(String)} 显式路由，
 * 避免某一策略因 key 不存在抛异常而短路后续自定义策略；无任何策略声明支持时直接抛出 {@link IdsErrorCodeEnum#KEY_NOT_EXISTS}。
 *
 * @author snowball
 * @version 1.0
 */
public class IdGenRegistry {

    private final List<IDGen> idGens;

    public IdGenRegistry(List<IDGen> idGens) {
        this.idGens = idGens == null ? List.of() : idGens.stream().filter(IDGen::supportsKey).collect(
                Collectors.toList());
    }

    /**
     * 判断当前注册表中是否存在至少一个按业务 key 发号的 {@link IDGen} 策略。
     *
     * @return 存在可用 key-based 发号器返回 {@code true}
     */
    public boolean hasKeyBasedGen() {
        return !idGens.isEmpty();
    }

    public Result get(String key) {
        if (idGens.isEmpty()) {
            throw new IllegalStateException("没有可用的 IDGen 实现");
        }
        boolean matchedAny = false;
        for (IDGen idGen : idGens) {
            if (idGen.supports(key)) {
                matchedAny = true;
                Result result = idGen.get(key);
                if (result != null) {
                    return result;
                }
            }
        }
        if (!matchedAny) {
            throw new BusinessException(IdsErrorCodeEnum.KEY_NOT_EXISTS);
        }
        throw new IllegalStateException("没有可用的 IDGen 实现处理 key=" + key);
    }

    public ResultList list(String key, int number) {
        if (idGens.isEmpty()) {
            throw new IllegalStateException("没有可用的 IDGen 实现");
        }
        boolean matchedAny = false;
        for (IDGen idGen : idGens) {
            if (idGen.supports(key)) {
                matchedAny = true;
                ResultList result = idGen.list(key, number);
                if (result != null) {
                    return result;
                }
            }
        }
        if (!matchedAny) {
            throw new BusinessException(IdsErrorCodeEnum.KEY_NOT_EXISTS);
        }
        throw new IllegalStateException("没有可用的 IDGen 实现处理 key=" + key);
    }

    public <T extends IDGen> T find(Class<T> type) {
        for (IDGen idGen : idGens) {
            if (type.isInstance(idGen)) {
                return type.cast(idGen);
            }
        }
        return null;
    }
}
