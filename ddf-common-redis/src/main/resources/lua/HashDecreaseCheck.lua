-- 该脚本的作用是在hash递减时进行下限判定，如果小于下限则回退本次减少数值， 脚本提供递减和判断以及回退的整个原子性保证
local field = ARGV[1]
local step = tonumber(ARGV[2]);
local limit = tonumber(ARGV[3]);
-- 过期时间为可选参数；Java 侧可能把 null 序列化成字符串 "null"，tonumber 失败即为 nil，与缺省行为一致
local expire = tonumber(ARGV[4]);
local result = tonumber(redis.call('HINCRBYFLOAT', KEYS[1], field, -step))
if (result < limit) then
    -- 超出限制将值加回去
    redis.call('HINCRBYFLOAT', KEYS[1], field, step)
    -- 回滚后同样需要处理首次过期时间：递减场景本次新建field意味着原值为0（result = -step），不补设置TTL会残留永久key
    -- TTL < 0 守卫与 HashBatchIncreaseCheck/MultipleHashIncreaseCheck 保持一致，避免刷新已有key的过期时间
    if (expire and expire > 0 and (result + step) == 0 and redis.call("TTL", KEYS[1]) < 0) then
        redis.call('EXPIRE', KEYS[1], expire)
    end
    return cjson.encode({ limited = 1, currentCount = limit, maxCount = limit })
end
-- 首次的话设置过期时间，递减场景原值为0等价于 result + step == 0；数值来回浮动也会造成表达式满足，属于已知近似
if (expire and expire > 0 and (result + step) == 0) then
    redis.call('EXPIRE', KEYS[1], expire)
end
return cjson.encode({ limited = 0, currentCount = result, maxCount = limit })
