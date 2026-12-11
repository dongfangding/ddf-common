-- 对一个 hash 类型的 key 进行全量覆盖：先删除 key, 再执行 HSET 写入全部 field/value。
-- 用于替换"先 delete 再 hPutAll"两步操作, 避免并发场景下其他线程在两步之间看到空 key。
-- KEYS[1]: Redis 哈希 Key
-- ARGV[1]: JSON 编码的 map 字符串，例如 {"field1":"value1","field2":"value2"}

local mapJson = ARGV[1]
-- 空 map 仅删除 key
if (not mapJson) or mapJson == '' or mapJson == '{}' then
    redis.call('DEL', KEYS[1])
    return '0'
end

local entries = cjson.decode(mapJson)

redis.call('DEL', KEYS[1])

local args = { KEYS[1] }
for field, value in pairs(entries) do
    table.insert(args, field)
    table.insert(args, tostring(value))
end

-- 分批 HSET，规避 unpack 的 Lua 栈上限（约 8000 元素，即约 4000 个 field）：
-- 全部写入在同一个脚本内仍是原子的，但避免大 map 时 DEL 已成功而 HSET 因栈溢出失败导致数据丢失
if #args > 1 then
    local chunk = 500 * 2
    local idx = 2
    while idx <= #args do
        local batch = { KEYS[1] }
        for _ = 1, chunk do
            if idx > #args then
                break
            end
            batch[#batch + 1] = args[idx]
            idx = idx + 1
        end
        redis.call('HSET', unpack(batch))
    end
end

-- 返回字符串而非 Lua number：RedisScript<String> 声明下 Lua number 会以原生 Long 穿透，强转 String 报错
return tostring(#args - 1)
