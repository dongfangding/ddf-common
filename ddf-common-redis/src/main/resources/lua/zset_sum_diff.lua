-- 双 ZSET 汇总差值脚本
-- KEYS[1] = 第一个 ZSET key（如 spend）
-- KEYS[2] = 第二个 ZSET key（如 reward）
-- 返回: total1|total2|diff（第一个总和 | 第二个总和 | 差值）
-- 分数按整数口径汇总：每个 member 的分数先向下取整再累加，与 Java 侧 Long 解析契约一致
--
-- 集群部署注意：脚本同时访问两个 key，Redis Cluster 要求多 key 处于同一 slot，否则报 CROSSSLOT。
-- 两个 key 互不相关时无法共用 hash tag，本脚本仅适用于单机 / 非集群模式。
--
-- 基数说明：脚本对两个 ZSET 各执行一次 ZRANGE 0 -1 全量扫描，开销与成员总数线性相关，
-- 且脚本在 Redis 主线程原子执行。请为这两个 key 设置保留策略（成员数上限或时间窗口），
-- 否则单次调用会随成员增长长时间阻塞 Redis 主线程。
local key1 = KEYS[1]
local key2 = KEYS[2]

local function sumZset(key)
    local total = 0
    local members = redis.call('zrange', key, 0, -1, 'WITHSCORES')
    for i = 1, #members, 2 do
        -- 先向下取整再累加：与"分数按整数口径汇总"的约定一致，
        -- 也避免先累加小数再取整时丢失个位（例如 1.5 + 1.5 会被算成 3 而不是 2）
        total = total + math.floor(tonumber(members[i + 1]) or 0)
    end
    return total
end

local total1 = sumZset(key1)
local total2 = sumZset(key2)
local diff = total1 - total2

-- %.14g 的默认数字转字符串对 ≥1e14 会输出科学计数法、对小数输出非整数字符串，Java 侧 Long 解析会失败；
-- 统一格式化为整数，保证返回契约可解析
return string.format('%d|%d|%d', total1, total2, diff)
