-- zset+hash 业务快照原子移除：ZREM 成员 + HDEL 快照，与 ZsetSnapshotWrite.lua 成对对称。
-- 用于"带 score 排名的业务快照数据"场景，避免"移除→并发重加"之间快照被误删或残留。
-- 集群部署注意：baseKey 与 baseKey..":snapshot" 需落在同一 slot，baseKey 应包含 hash tag（如 biz:{userId}），否则 CROSSSLOT 报错。
-- KEYS[1]: zset 基础 key
-- KEYS[2]: hash 快照 key（派生自基础 key + ":snapshot"）
-- ARGV[1]: member
-- 返回 '1' 移除成功；'0' 成员不存在不做任何改动。
-- 注意必须返回字符串：RedisScript<String> 声明下 Lua number 会被原生 Long 穿透，强转 String 报错

local removed = redis.call('ZREM', KEYS[1], ARGV[1])
if removed == 0 then
    return '0'
end

redis.call('HDEL', KEYS[2], ARGV[1])

return '1'
