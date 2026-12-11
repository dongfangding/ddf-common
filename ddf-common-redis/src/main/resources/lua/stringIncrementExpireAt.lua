--
-- Created by IntelliJ IDEA.
-- User: Administrator
-- Date: 2021/1/16 0016
-- Time: 14:47
-- To change this template use File | Settings | File Templates.
--
-- string 的key
local stringKey = KEYS[1]
-- 对value的变动补偿， 可以为负数
local step = tonumber(ARGV[1])
-- 过期时间
local expireAt = tonumber(ARGV[2])
-- check 值是否已存在, 不存在先插入key，并初始化值
local keyExist = redis.call("EXISTS", KEYS[1]);
if (keyExist < 1) then
    redis.call("SET", KEYS[1], 0)
    -- 设置过期时间
    redis.call("EXPIREAT", KEYS[1], expireAt)
end
-- 做递增或递减操作
redis.call("INCRBY", KEYS[1], step)

-- 返回最新结果：INCRBY 的整数回复在 Lua 侧是 double，超过 2^53 会丢精度，
-- 且靠近 Long.MAX_VALUE 时会舍入成 2^63 导致 Java 侧 Long.parseLong 抛 NumberFormatException；
-- GET 返回的是 bulk string（整数十进制字符串），int64 全范围精确。
-- 取值仍在同一个脚本内完成，不额外增加网络往返。
-- 由于使用 stringRedisTemplate，返回值用string，否则值转换有问题
return tostring(redis.call("GET", KEYS[1]))

