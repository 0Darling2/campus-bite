package com.hmdp.seckill.service;

import com.hmdp.common.api.Result;
import com.hmdp.seckill.client.SeckillMetaClient;
import com.hmdp.seckill.dto.SeckillOrderMessage;
import com.hmdp.seckill.dto.SeckillVoucherMeta;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * D4 秒杀核心逻辑单测（不启动 Spring / Redis，Mock 全部依赖）：
 * 成功扣减并投递消息、库存不足、重复下单、明确失败补偿、投递结果未知转待对账、懒预热重试、
 * 时间窗/不存在校验，以及 S5 Lua 脚本不含 XADD 的源码断言。
 */
class SeckillServiceTest {

    private StringRedisTemplate rt;
    private ValueOperations<String, String> valueOps;
    private RedisIdWorker idWorker;
    private SeckillMetaService metaService;
    private SeckillMetaClient metaClient;
    private SeckillMessagePublisher publisher;
    private SeckillService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        rt = Mockito.mock(StringRedisTemplate.class);
        valueOps = Mockito.mock(ValueOperations.class);
        when(rt.opsForValue()).thenReturn(valueOps);
        idWorker = Mockito.mock(RedisIdWorker.class);
        metaService = Mockito.mock(SeckillMetaService.class);
        metaClient = Mockito.mock(SeckillMetaClient.class);
        publisher = Mockito.mock(SeckillMessagePublisher.class);
        service = new SeckillService(rt, idWorker, metaService, metaClient, publisher);
        ReflectionTestUtils.setField(service, "compensateMarkerTtlSeconds", 604800L);
    }

    private SeckillVoucherMeta meta(long id, int stock, LocalDateTime begin, LocalDateTime end) {
        SeckillVoucherMeta m = new SeckillVoucherMeta();
        m.setVoucherId(id);
        m.setShopId(1L);
        m.setTitle("双人套餐");
        m.setPrice(990L);
        m.setActualValue(3000L);
        m.setStatus(1);
        m.setStock(stock);
        m.setBeginTime(begin);
        m.setEndTime(end);
        return m;
    }

    private SeckillVoucherMeta activeMeta(long id) {
        return meta(id, 10, LocalDateTime.now().minusHours(1), LocalDateTime.now().plusHours(1));
    }

    @Test
    void seckillSuccessDeductsAndPublishesMessage() {
        when(metaService.getMeta(9001L)).thenReturn(activeMeta(9001L));
        when(idWorker.nextId("order")).thenReturn(555001L);
        when(rt.execute(any(RedisScript.class), anyList(), any(), any())).thenReturn(0L);
        when(publisher.publish(any(SeckillOrderMessage.class))).thenReturn(DeliveryOutcome.DELIVERED);

        Result<Long> result = service.seckill(9001L, 1010L);

        assertTrue(result.getSuccess());
        assertEquals(555001L, result.getData());
        ArgumentCaptor<SeckillOrderMessage> captor = ArgumentCaptor.forClass(SeckillOrderMessage.class);
        verify(publisher).publish(captor.capture());
        SeckillOrderMessage msg = captor.getValue();
        assertEquals(555001L, msg.getOrderId());
        assertEquals(1010L, msg.getUserId());
        assertEquals(9001L, msg.getVoucherId());
        assertEquals(1L, msg.getShopId());
        assertEquals("双人套餐", msg.getTitle());
        assertEquals(990L, msg.getPrice());
    }

    @Test
    void seckillRejectsSoldOut() {
        when(metaService.getMeta(9001L)).thenReturn(activeMeta(9001L));
        when(idWorker.nextId("order")).thenReturn(555002L);
        when(rt.execute(any(RedisScript.class), anyList(), any(), any())).thenReturn(1L);

        Result<Long> result = service.seckill(9001L, 1010L);

        assertFalse(result.getSuccess());
        assertEquals("库存不足", result.getErrorMsg());
        verify(publisher, never()).publish(any());
    }

    @Test
    void seckillRejectsDuplicateOrder() {
        when(metaService.getMeta(9001L)).thenReturn(activeMeta(9001L));
        when(idWorker.nextId("order")).thenReturn(555003L);
        when(rt.execute(any(RedisScript.class), anyList(), any(), any())).thenReturn(2L);

        Result<Long> result = service.seckill(9001L, 1010L);

        assertFalse(result.getSuccess());
        assertEquals("不能重复下单", result.getErrorMsg());
        verify(publisher, never()).publish(any());
    }

    @Test
    void seckillSendFailureTriggersCompensationAndReturnsBusy() {
        when(metaService.getMeta(9001L)).thenReturn(activeMeta(9001L));
        when(idWorker.nextId("order")).thenReturn(555004L);
        when(rt.execute(any(RedisScript.class), anyList(), any(), any())).thenReturn(0L, 1L);
        when(publisher.publish(any(SeckillOrderMessage.class))).thenReturn(DeliveryOutcome.FAILED);

        Result<Long> result = service.seckill(9001L, 1010L);

        assertFalse(result.getSuccess());
        assertEquals("系统繁忙，请稍后重试", result.getErrorMsg());
        // 第二次 execute 是补偿脚本，keys 必须包含库存/已下单集合/补偿幂等标记
        ArgumentCaptor<java.util.List> keysCaptor = ArgumentCaptor.forClass(java.util.List.class);
        verify(rt, times(2)).execute(any(RedisScript.class), keysCaptor.capture(), any(), any());
        java.util.List<String> keys = keysCaptor.getAllValues().get(1);
        assertEquals("seckill:stock:9001", keys.get(0));
        assertEquals("seckill:order:9001", keys.get(1));
        assertEquals("seckill:compensated:555004", keys.get(2));
    }

    @Test
    void seckillLazyPreheatsMissingStockKeyThenRetries() {
        when(metaService.getMeta(9001L)).thenReturn(activeMeta(9001L));
        when(idWorker.nextId("order")).thenReturn(555005L);
        when(rt.execute(any(RedisScript.class), anyList(), any(), any())).thenReturn(-1L, 0L);
        when(valueOps.setIfAbsent("seckill:stock:9001", "10")).thenReturn(true);
        when(publisher.publish(any(SeckillOrderMessage.class))).thenReturn(DeliveryOutcome.DELIVERED);

        Result<Long> result = service.seckill(9001L, 1010L);

        assertTrue(result.getSuccess());
        verify(valueOps).setIfAbsent("seckill:stock:9001", "10");
        verify(rt, times(2)).execute(any(RedisScript.class), anyList(), any(), any());
    }

    @Test
    void seckillUnknownOutcomeKeepsReservationAndRecordsPendingInsteadOfCompensating() {
        when(metaService.getMeta(9001L)).thenReturn(activeMeta(9001L));
        when(idWorker.nextId("order")).thenReturn(555006L);
        when(rt.execute(any(RedisScript.class), anyList(), any(), any())).thenReturn(0L);
        when(publisher.publish(any(SeckillOrderMessage.class))).thenReturn(DeliveryOutcome.UNKNOWN);

        Result<Long> result = service.seckill(9001L, 1010L);

        // 超时等“未知”结果：视为已受理并返回 orderId，不能立即回补 Redis（消息可能已入队）
        assertTrue(result.getSuccess());
        assertEquals(555006L, result.getData());
        // 只执行了预扣脚本，没有执行补偿脚本
        verify(rt, times(1)).execute(any(RedisScript.class), anyList(), any(), any());
        // 登记待对账记录：seckill:pending:{orderId} = voucherId:userId:createdAtMillis，TTL 1800s
        ArgumentCaptor<String> valueCaptor = ArgumentCaptor.forClass(String.class);
        verify(valueOps).set(eq("seckill:pending:555006"), valueCaptor.capture(), eq(1800L), eq(java.util.concurrent.TimeUnit.SECONDS));
        String[] parts = valueCaptor.getValue().split(":");
        assertEquals(3, parts.length);
        assertEquals("9001", parts[0]);
        assertEquals("1010", parts[1]);
        assertTrue(Long.parseLong(parts[2]) > 0);
    }

    @Test
    void seckillRejectsMissingVoucherWithoutScript() {
        when(metaService.getMeta(9002L)).thenReturn(null);

        Result<Long> result = service.seckill(9002L, 1010L);

        assertFalse(result.getSuccess());
        assertEquals("优惠券不存在", result.getErrorMsg());
        verify(rt, never()).execute(any(RedisScript.class), anyList(), any(), any());
    }

    @Test
    void seckillRejectsEndedAndNotStartedWindows() {
        when(metaService.getMeta(9003L)).thenReturn(
                meta(9003L, 5, LocalDateTime.now().minusHours(2), LocalDateTime.now().minusHours(1)));
        Result<Long> ended = service.seckill(9003L, 1010L);
        assertFalse(ended.getSuccess());
        assertEquals("秒杀已结束", ended.getErrorMsg());

        when(metaService.getMeta(9004L)).thenReturn(
                meta(9004L, 5, LocalDateTime.now().plusHours(1), LocalDateTime.now().plusHours(2)));
        Result<Long> notStarted = service.seckill(9004L, 1010L);
        assertFalse(notStarted.getSuccess());
        assertEquals("秒杀尚未开始", notStarted.getErrorMsg());
        verify(rt, never()).execute(any(RedisScript.class), anyList(), any(), any());
    }

    @Test
    void preheatUsesSetIfAbsentSoRestartNeverOverwritesLiveStock() {
        when(metaClient.listVouchers()).thenReturn(java.util.Arrays.asList(
                meta(9001L, 10, null, null), meta(9002L, 5, null, null)));
        when(valueOps.setIfAbsent("seckill:stock:9001", "10")).thenReturn(true);
        when(valueOps.setIfAbsent("seckill:stock:9002", "5")).thenReturn(false);

        service.preheat();

        verify(valueOps).setIfAbsent("seckill:stock:9001", "10");
        verify(valueOps).setIfAbsent("seckill:stock:9002", "5");
    }

    @Test
    void seckillLuaContainsNoStreamWrite() throws Exception {
        for (String path : new String[]{"lua/seckill.lua", "lua/seckill_compensate.lua",
                "../campus-legacy/src/main/resources/seckill.lua"}) {
            // 前两个从当前模块 classpath 读取；legacy 文件单独按相对路径读取（若不在工作目录则跳过）
            String text;
            if (path.startsWith("..")) {
                java.nio.file.Path p = java.nio.file.Paths.get(path);
                if (!java.nio.file.Files.exists(p)) {
                    continue;
                }
                text = new String(java.nio.file.Files.readAllBytes(p), StandardCharsets.UTF_8);
            } else {
                try (InputStream in = getClass().getClassLoader().getResourceAsStream(path)) {
                    assertNotNull(in, "缺少资源 " + path);
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                    text = new String(out.toByteArray(), StandardCharsets.UTF_8);
                }
            }
            assertFalse(text.toLowerCase().contains("xadd"), path + " 不应包含 stream 写入命令");
            assertFalse(text.toLowerCase().contains("stream.orders"), path + " 不应再写 stream.orders");
        }
    }
}
