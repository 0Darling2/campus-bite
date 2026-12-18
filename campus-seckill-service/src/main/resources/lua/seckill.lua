-- D4 秒杀预检 Lua（原子执行，单节点 Redis；seckill-service 调用）
-- 修复旧脚本缺口：删除无人消费的旧 Stream 写入（P-08 / S5），消息统一由 seckill-service 发 RabbitMQ
-- 返回值约定：-1 库存 key 不存在（需要服务端懒预热后重试） / 1 库存不足 / 2 重复下单 / 0 抢购资格通过
-- 参数：ARGV[1]=voucherId  ARGV[2]=userId

local voucherId = ARGV[1]
local userId = ARGV[2]

-- 1) 数据 key：秒杀库存 + 已下单用户集合（一人一单）
local stockKey = 'seckill:stock:' .. voucherId
local orderKey = 'seckill:order:' .. voucherId

-- 2) 读取库存；key 不存在返回 -1（由 seckill-service 懒预热后重试）
local stock = tonumber(redis.call('get', stockKey))
if stock == nil then
    return -1
end

-- 3) 先判断用户是否已经下过单（一人一单）：
--    放在库存判断之前，保证已下单用户即使遇到卖光/重复请求也能稳定得到“不能重复下单”(2)，
--    与 §10.3 S2 验收“一人一单 1 次成功，重复返回 2”一致
if redis.call('sismember', orderKey, userId) == 1 then
    return 2
end

-- 3.5) 再判断库存是否充足
if stock <= 0 then
    return 1
end

-- 4) 扣减 Redis 库存 + 记录下单用户（原子执行，不会超卖/一人多单）
redis.call('incrby', stockKey, -1)
redis.call('sadd', orderKey, userId)

-- 5) 返回 0 表示秒杀资格校验通过；后续由应用层发送 RabbitMQ 消息异步落单
return 0
