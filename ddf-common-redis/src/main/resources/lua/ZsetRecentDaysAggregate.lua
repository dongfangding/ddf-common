-- 近 N 日 ZSET 汇总脚本（增加 / 查询通用）
-- KEYS[1] = ZSET key，member 均为 yyyyMMdd 格式日期
-- ARGV[1] = 当前业务日期 (yyyyMMdd)
-- ARGV[2] = 本次增加分数（查询时传 0）
-- ARGV[3] = 汇总天数
-- ARGV[4] = 是否包含今日 ("1" / "0")
-- ARGV[5] = 最大保留天数（声明用；实际保留窗口由 ARGV[8] 决定）
-- ARGV[6] = 是否仅查询 ("1" / "0")
-- ARGV[7] = 汇总窗口起始日期 (yyyyMMdd)，早于该日期的成员不计入汇总
-- ARGV[8] = 保留窗口起始日期 (yyyyMMdd)，写路径会清理该窗口之前的成员
--           —— 保留窗口的唯一权威来源；写路径缺失时脚本直接报错，
--              否则旧成员永不清理，ZSET 每天无限增长一个成员
-- ARGV[9] = 是否清理"晚于当日"的未来成员 ("1" / "0")，默认 "0"
--           多实例各自推算业务日期时，时钟靠前的实例会误删时钟靠后实例刚写入的次日数据，
--           因此默认不清理；确需清理脏数据时由调用方显式开启
local key = KEYS[1]
local day = ARGV[1]
local score = tonumber(ARGV[2]) or 0
local days = tonumber(ARGV[3]) or 1
local includeToday = ARGV[4] == '1'
local queryOnly = ARGV[6] == '1'
-- 直接 EVAL 调用未传汇总边界时给兜底值，保证字符串比较可用
local daysStartDay = ARGV[7] or '00000000'
local cleanFutureMembers = ARGV[9] == '1'

-- 保留策略的边界必须在任何写操作之前校验，缺失时显式失败而不是静默失效
if not queryOnly and (not ARGV[8] or ARGV[8] == '') then
    return redis.error_reply('ERR ARGV[8] (retainStartDay) is required on write path')
end
local retainStartDay = ARGV[8] or '00000000'

if not queryOnly and score ~= 0 then
    redis.call('zincrby', key, score, day)
end

-- 拉全部 member 及分数，按窗口边界过滤（yyyyMMdd 字典序即日期序）
local members = redis.call('zrange', key, 0, -1, 'WITHSCORES')
local allDates = {}
local expired = {}
for i = 1, #members, 2 do
    local member = members[i]
    -- 汇总只统计 [daysStartDay, day] 区间内的日期
    if member >= daysStartDay and member <= day and (includeToday or member ~= day) then
        table.insert(allDates, { member = member, score = tonumber(members[i + 1]) or 0 })
    end
    -- 保留窗口之前的成员在写路径清理
    if not queryOnly and member < retainStartDay then
        table.insert(expired, member)
        -- 晚于当日的成员（时钟超前脏数据）仅在显式开启 cleanFutureMembers 时才清理，
        -- 否则多实例场景下时钟靠前的实例会误删他实例刚写入的次日数据
    elseif not queryOnly and cleanFutureMembers and member > day then
        table.insert(expired, member)
    end
end

-- 按日期倒序（最新在前）
table.sort(allDates, function(a, b)
    return a.member > b.member
end)

-- 写路径清理过期成员，分批 ZREM 规避 unpack 的 Lua 栈上限
if not queryOnly and #expired > 0 then
    local batchSize = 500
    for s = 1, #expired, batchSize do
        local e = math.min(s + batchSize - 1, #expired)
        local batch = {}
        for j = s, e do
            batch[#batch + 1] = expired[j]
        end
        redis.call('zrem', key, unpack(batch))
    end
end

-- 取 [daysStartDay, day] 窗口内前 days 个汇总
local totalScore = 0
local actualDayCount = 0
for i = 1, math.min(#allDates, days) do
    totalScore = totalScore + allDates[i].score
    actualDayCount = actualDayCount + 1
end

-- Java 侧 ZsetRecentDaysAggregateResponse.totalScore 是 Long，
-- cjson 默认以约 14 位有效数字输出：小数会渲染成 3.5 导致 Jackson 映射 Long 直接失败，
-- 大额还会被舍入或输出科学计数法，因此统一按整数口径输出（与 zset_sum_diff.lua 保持同一约定）
return string.format('{"totalScore":%d,"actualDayCount":%d}', math.floor(totalScore), actualDayCount)
