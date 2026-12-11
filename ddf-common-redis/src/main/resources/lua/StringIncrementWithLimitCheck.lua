-- 该脚本的作用是在string自增时进行上限判定，如果超出上限则回退本次增加数值， 脚本提供自增和判断以及回退的整个原子性保证
local step = tonumber(ARGV[1]);
local limit = tonumber(ARGV[2]);
-- 过期时间为可选参数；Java 侧可能把 null 序列化成字符串 "null"，tonumber 失败即为 nil，与缺省行为一致
local expireSeconds = tonumber(ARGV[3]);
local result = redis.call('INCRBY', KEYS[1], step)
if (result > limit) then
    -- 超出限制将值减回去
    redis.call('INCRBY', KEYS[1], -step)
    -- 回滚后同样需要处理首次过期时间：若本次自增新建了key（原值为0），不补设置TTL的话会残留一个永久key
    if (expireSeconds and expireSeconds > 0 and (result - step) == 0) then
        redis.call('EXPIRE', KEYS[1], expireSeconds)
    end
    return cjson.encode({ limited = 1, currentCount = limit, maxCount = limit })
end
-- 首次的话设置过期时间，result - step == 0简单表示首次，如果数值来回浮动也会造成表达式满足，比如+6 + 4 - 10
if (expireSeconds and expireSeconds > 0 and (result - step) == 0) then
    redis.call('EXPIRE', KEYS[1], expireSeconds)
end
return cjson.encode({ limited = 0, currentCount = result, maxCount = limit })
