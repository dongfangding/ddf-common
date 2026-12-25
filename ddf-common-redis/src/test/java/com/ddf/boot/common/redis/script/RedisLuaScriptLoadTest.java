package com.ddf.boot.common.redis.script;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.script.RedisScript;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 校验 RedisLuaScript 全部脚本资源可加载。
 * RedisScript.of(ClassPathResource, Class) 在初始化时即读取脚本内容，
 * 资源缺失或为空会在接口初始化阶段直接抛错。
 *
 * @author Snowball
 */
class RedisLuaScriptLoadTest {

    @Test
    @DisplayName("全部 Lua 脚本常量应加载成功且 sha1 非空")
    void allLuaScriptsShouldLoad() throws IllegalAccessException {
        List<String> scriptNames = new ArrayList<>();
        for (Field field : RedisLuaScript.class.getFields()) {
            if (RedisScript.class.isAssignableFrom(field.getType())) {
                RedisScript<?> script = (RedisScript<?>) field.get(null);
                assertNotNull(script, field.getName() + " 脚本未加载");
                assertNotNull(script.getSha1(), field.getName() + " sha1 为空");
                scriptNames.add(field.getName());
            }
        }
        assertTrue(scriptNames.containsAll(
                        List.of("HASH_PUT_ALL_OVERWRITE", "ZSET_RECENT_DAYS_AGGREGATE", "ZSET_SNAPSHOT_WRITE",
                                "ZSET_SNAPSHOT_READ", "ZSET_SNAPSHOT_REMOVE", "ZSET_SUM_DIFF")),
                "新增脚本未注册到 RedisLuaScript");
    }
}
