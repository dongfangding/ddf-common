-- 该脚本的作用是在hash自增时进行上下限判定（递增的值可以是正负数），如果超出上限则数值为传入的最大最小限制值
local field = ARGV[1]
local step = tonumber(ARGV[2])
-- 过期时间为可选参数；Java 侧可能把 null 序列化成字符串 "null"，tonumber 失败即为 nil，与缺省行为一致
local ttlSeconds = tonumber(ARGV[5])
local result = tonumber(redis.call('HINCRBYFLOAT', KEYS[1], field, step))
local minValue = tonumber(ARGV[3]) or nil
local maxValue = tonumber(ARGV[4]) or nil
-- 最小值，可以为空，则代表不限制
if (minValue ~= nil and result < minValue) then
    -- 超出最小限制将值设置允许的最小值
    redis.call('HSET', KEYS[1], field, minValue)
    -- 与正常路径一致：首次写入（key 无 TTL）时补过期时间，避免回滚类分支产生永久 key
    if (ttlSeconds and ttlSeconds > 0 and redis.call('TTL', KEYS[1]) < 0) then
        redis.call('EXPIRE', KEYS[1], ttlSeconds)
    end
    -- actualStep代表实际递增的值
    return cjson.encode({ limited = 1, actualStep = minValue - (result - step), currentValue = minValue })
end
-- 最大值，可以为空，则代表不限制
if (maxValue ~= nil and result > maxValue) then
    -- 超出最大限制将值设置允许的最大值
    redis.call('HSET', KEYS[1], field, maxValue)
    if (ttlSeconds and ttlSeconds > 0 and redis.call('TTL', KEYS[1]) < 0) then
        redis.call('EXPIRE', KEYS[1], ttlSeconds)
    end
    -- actualStep代表实际递增的值
    return cjson.encode({ limited = 1, actualStep = maxValue - (result - step), currentValue = maxValue })
end
-- 一次性语义：只在 key 无 TTL 时设置过期时间，持续调用不滑动过期时间
if (ttlSeconds and ttlSeconds > 0 and redis.call('TTL', KEYS[1]) < 0) then
    redis.call('EXPIRE', KEYS[1], ttlSeconds)
end
return cjson.encode({ limited = 0, actualStep = step, currentValue = result })
