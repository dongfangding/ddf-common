-- 通过扫描截止时间点， 并且删除扫描到的数据，用来做一些数据清理并且返回扫描到的数据
-- KEYS:
-- 1: scanKey (要扫描的key)

-- ARGV
-- 1:scanLimitTime (扫描的截止点)
local scanKey = KEYS[1]

local min = ARGV[1]
local max = ARGV[2]
local tables = redis.call('ZRANGEBYSCORE', scanKey, min, max)

-- 脚本内执行是原子的，查询之后没有其他命令插入，直接用一条 ZREMRANGEBYSCORE 删除整个区间即可，
-- 比逐条 ZREM 少 M-1 次命令
if #tables > 0 then
    redis.call('ZREMRANGEBYSCORE', scanKey, min, max)
end

return cjson.encode(tables)

