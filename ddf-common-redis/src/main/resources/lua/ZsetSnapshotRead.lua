-- zset+hash 业务快照分页读取：ZREVRANGE 排名页 + HMGET 快照 + ZCARD 总数，一次脚本往返完成。
-- 与 ZsetSnapshotWrite.lua 配套使用（快照 key = zset 基础 key + ":snapshot"）。
-- 集群部署注意：baseKey 与 baseKey..":snapshot" 需落在同一 slot，baseKey 应包含 hash tag（如 biz:{userId}），否则 CROSSSLOT 报错。
-- KEYS[1]: zset 基础 key，member=业务标识，score=业务时间
-- KEYS[2]: hash 快照 key
-- ARGV[1]: start index（0 起）
-- ARGV[2]: end index（含）
-- 返回 JSON: {
--    totalElements = n,
--    list = [
--       { member = ..., score = ..., snapshotJson = ... },
--       ...
--    ]
-- }
-- 按 score 倒序；快照缺失时 snapshotJson 为 null（以 zset 成员为身份事实来源）

local startIdx = tonumber(ARGV[1])
local endIdx = tonumber(ARGV[2])
if not startIdx or not endIdx or startIdx < 0 or endIdx < startIdx then
    return redis.error_reply('ERR invalid range: ' .. tostring(ARGV[1]) .. ',' .. tostring(ARGV[2]))
end
-- 分批只解除了 unpack 的栈上限，开销上限依然存在：脚本在 Redis 主线程原子执行，
-- 页大小不受限会让单次调用退化成整表扫描（ZREVRANGE 全量 + HMGET 全量 + 全量编码），
-- 长时间阻塞其它请求，因此这里设置硬上限
local maxPageSize = 10000
if endIdx - startIdx + 1 > maxPageSize then
    return redis.error_reply('ERR page size exceeds limit: ' .. tostring(endIdx - startIdx + 1)
            .. ', max: ' .. tostring(maxPageSize))
end

local rawList = redis.call('ZREVRANGE', KEYS[1], startIdx, endIdx, 'WITHSCORES')

local members = {}
for i = 1, #rawList, 2 do
    members[#members + 1] = rawList[i]
end

-- 分批 HMGET 获取快照，规避 unpack 的 Lua 栈上限（约 8000 元素），分页大小不再受限
local snapshots = {}
if #members > 0 then
    local batchSize = 1000
    for s = 1, #members, batchSize do
        local e = math.min(s + batchSize - 1, #members)
        local batch = {}
        for j = s, e do
            batch[#batch + 1] = members[j]
        end
        local part = redis.call('HMGET', KEYS[2], unpack(batch))
        for j = 1, #part do
            snapshots[s + j - 1] = part[j]
        end
    end
end

local resultList = {}
if cjson.empty_array_mt then
    setmetatable(resultList, cjson.empty_array_mt)
end

for i = 1, #members do
    local snapshot = snapshots[i]
    if snapshot == false then
        -- HMGET 缺失字段返回 Lua false，cjson 会编码成 JSON false 而非 null，统一归一化为 null
        snapshot = cjson.null
    end
    table.insert(resultList, {
        member = members[i],
        score = tonumber(rawList[i * 2]),
        snapshotJson = snapshot
    })
end

local result = {
    totalElements = redis.call('ZCARD', KEYS[1]),
    list = resultList
}

local jsonResult = cjson.encode(result)

if not cjson.empty_array_mt then
    -- 兼容无 empty_array_mt 的 cjson：空 list 会被编码成 {}，替换回 []
    jsonResult = string.gsub(jsonResult, '"list":%s*{}', '"list":[]')
end

return jsonResult
