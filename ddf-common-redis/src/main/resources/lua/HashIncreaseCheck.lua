-- 该脚本的作用是在hash自增时进行上限判定，如果超出上限则回退本次增加数值， 脚本提供自增和判断以及回退的整个原子性保证
local field = ARGV[1]
local step = tonumber(ARGV[2]);
local limit = tonumber(ARGV[3]);
-- 过期时间为可选参数；Java 侧可能把 null 序列化成字符串 "null"，tonumber 失败即为 nil，与缺省行为一致
local expire = tonumber(ARGV[4]);
-- HINCRBYFLOAT 返回 bulk string（Lua 侧为字符串），必须转成 number，否则下方与 limit 的比较会抛
-- "attempt to compare string with number"，且 cjson 也会把 currentCount 编码成字符串
local result = tonumber(redis.call('HINCRBYFLOAT', KEYS[1], field, step))
if (result > limit) then
    -- 超出限制将值减回去
    redis.call('HINCRBYFLOAT', KEYS[1], field, -step)
    -- 回滚后同样需要处理首次过期时间：若本次自增新建了field（原值为0），不回滚设置TTL的话会残留一个永久key
    -- TTL < 0 守卫与 HashBatchIncreaseCheck/MultipleHashIncreaseCheck 保持一致，避免刷新已有key的过期时间
    if (expire and expire > 0 and (result - step) == 0 and redis.call("TTL", KEYS[1]) < 0) then
        redis.call('EXPIRE', KEYS[1], expire)
    end
    return cjson.encode({ limited = 1, currentCount = limit, maxCount = limit })
end
-- 首次的话设置过期时间，result - step == 0简单表示首次，如果数值来回浮动也会造成表达式满足，比如+6 + 4 - 10
if (expire and expire > 0 and (result - step) == 0) then
    redis.call('EXPIRE', KEYS[1], expire)
end
return cjson.encode({ limited = 0, currentCount = result, maxCount = limit })
