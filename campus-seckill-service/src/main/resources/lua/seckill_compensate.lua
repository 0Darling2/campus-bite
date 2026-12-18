-- D4 秒杀发送失败补偿 Lua（M1/M2：发送异常/Confirm nack/Return 时回滚 Redis 预扣）
-- 幂等设计：seckill:compensated:{orderId} 标记 + SISMEMBER 校验，重复调用不会重复加库存/重复移除
-- KEYS[1]=seckill:stock:{voucherId}  KEYS[2]=seckill:order:{voucherId}  KEYS[3]=seckill:compensated:{orderId}
-- ARGV[1]=userId  ARGV[2]=补偿标记 TTL（秒）
-- 返回值：1 实际恢复成功；0 已补偿过或该用户并未占用名额（幂等跳过）

if redis.call('exists', KEYS[3]) == 1 then
    return 0
end

-- 用户不在已下单集合中：说明预扣并未生效（或已被别处恢复），只写幂等标记不再加库存
if redis.call('sismember', KEYS[2], ARGV[1]) == 0 then
    redis.call('set', KEYS[3], '1', 'EX', ARGV[2])
    return 0
end

-- 原子恢复：库存 +1、把用户从已下单集合移除、写补偿幂等标记
redis.call('incrby', KEYS[1], 1)
redis.call('srem', KEYS[2], ARGV[1])
redis.call('set', KEYS[3], '1', 'EX', ARGV[2])
return 1
