-- zset+hash 业务快照原子写入：ZADD 排名 + HSET 快照，ttl 大于 0 时对两个 key 成对设置过期。
-- 用于"带 score 排名的业务快照数据"场景，两个 key 必须同生共死，避免一步成功一步失败的中间态。
-- 集群部署注意：baseKey 与 baseKey..":snapshot" 需落在同一 slot，baseKey 应包含 hash tag（如 biz:{userId}），否则 CROSSSLOT 报错。
-- KEYS[1]: zset 基础 key，member=业务标识，score=业务时间
-- KEYS[2]: hash 快照 key（派生自基础 key + ":snapshot"），field=业务标识，value=业务快照 JSON 字符串
-- ARGV[1]: member（zset member）
-- ARGV[2]: field（hash field，通常与 member 一致）
-- ARGV[3]: score（业务时间，数值）
-- ARGV[4]: snapshotJson（业务方自定义 JSON 快照，业务方自存自解析）
-- ARGV[5]: ttlSeconds，大于 0 时对两个 key 各设置一份过期时间，否则不设置过期（并清除历史遗留过期）
-- ARGV[6]: 写入模式，"nx"=member 不存在时才写入（返回 1），已存在返回 0 且不做任何改动；缺省或其他值=覆盖写入（返回 1）

-- ttl 在任何写操作之前解析并校验：EXPIRE 只接受整数秒，
-- 小数 / 越界值若不在写前拦截，EXPIRE 会在 ZADD/HSET 已生效之后报错，留下半写且不过期的状态
local ttlSeconds = tonumber(ARGV[5]) or 0
if ttlSeconds ~= math.floor(ttlSeconds) or ttlSeconds < 0 or ttlSeconds > 2147483647 then
    return redis.error_reply('ERR ttlSeconds must be a non-negative integer within EXPIRE range: '
            .. tostring(ARGV[5]))
end

-- 读/删路径（ZsetSnapshotRead/Remove、批量读取）都按 member 寻址 hash field，
-- field 与 member 不一致会写入永远读不回、也删不掉的孤儿 field，
-- 因此在首次写入之前直接拒绝，避免留下半写状态
if ARGV[2] ~= ARGV[1] then
    return redis.error_reply('ERR field must equal member, field: ' .. tostring(ARGV[2])
            .. ', member: ' .. tostring(ARGV[1]))
end

local mode = ARGV[6]
if mode == 'nx' then
    local added = redis.call('ZADD', KEYS[1], 'NX', ARGV[3], ARGV[1])
    if added == 0 then
        -- 返回字符串：RedisScript<String> 声明下 Lua number 会被原生 Long 穿透，强转 String 报错
        return '0'
    end
else
    redis.call('ZADD', KEYS[1], ARGV[3], ARGV[1])
end

redis.call('HSET', KEYS[2], ARGV[2], ARGV[4])

if ttlSeconds > 0 then
    redis.call('EXPIRE', KEYS[1], ttlSeconds)
    redis.call('EXPIRE', KEYS[2], ttlSeconds)
else
    -- 本次明确不过期，需清除历史写入遗留的过期时间，否则旧 EXPIRE 会继续生效
    redis.call('PERSIST', KEYS[1])
    redis.call('PERSIST', KEYS[2])
end

return '1'
