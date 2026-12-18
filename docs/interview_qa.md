# 校园食刻 · 面试问答与难点说明

> 配合根目录 [README](../README.md) 使用。目标不是背概念，而是能围绕 **“我做了什么、为什么这样做、边界在哪里、怎么证明”** 讲清楚项目。所有数据均可在 `docs/evidence/` 查到原始报告。

---

## 0. 一分钟项目介绍

校园食刻是一个面向高校场景的点餐平台个人项目，原始代码是黑马点评单体。我按 **Strangler（绞杀者）渐进拆分** 的思路做了改造：

- 先建 `campus-gateway` 统一入口，集中做 Token 鉴权、角色预检、Redis+Lua 限流、CORS、RequestId 和静态门户托管；
- 再按业务域拆出 `user / catalog / order / seckill / admin` 五个服务，`legacy` 只保留尚未迁出的旧接口，网关路由可以回退；
- 重点打磨了三条链路：**普通订单 Saga + 状态机 + 超时取消/对账**、**秒杀 Lua → RabbitMQ → order → catalog 最终一致链路**、**商家租户隔离与缓存一致性**；
- 管理端用 BFF 并行聚合三个域的统计并做部分降级；前端用 Vue 3 + TypeScript 做了学生 H5、商家工作台、管理员后台三端 MVP；
- 用 109 个单元测试、D1–D5 验收脚本（共 128 PASS）、Playwright E2E、压测和 Docker Compose 实测来验证，结果都保存在 `docs/evidence/`。

**一句话定位**：后端分布式一致性与工程化能力的展示型项目，不是生产级大流量系统，但对每条关键链路都能说清楚成功路径、失败路径和残留边界。

---

## 1. 为什么这么拆服务？为什么还保留 legacy？

**回答要点**

- 原单体里用户、菜品、订单、秒杀、管理统计的改动频率和一致性要求不同。直接大爆炸重写风险高，所以用绞杀者模式：
  1. 网关先接所有流量，鉴权和限流统一收口；
  2. 新接口按域落到新服务，网关按路径路由；
  3. 未迁移的旧接口继续走 `campus-legacy`，迁移期可以回退。
- 服务边界按“数据归属”切：
  - `campus_user`：账号、签到、商家绑定；
  - `campus_catalog`：档口、菜品、分类、套餐、评价、库存预占/释放、秒杀 DB 扣减；
  - `campus_order`：普通订单、秒杀落单、状态机、对账；
  - `campus_seckill`：秒杀资格与 Redis 预检，无业务库；
  - `campus_admin`：BFF，无 DataSource，只聚合统计。
- 跨域不直连对方数据库；只读统计/校验走 `/internal/**` 并带 `X-Internal-Token`。
- **如实说明**：`legacy` 里仍有未迁完的旧接口和旧 AI 工具，是过渡模块；旧秒杀入口已下线（404），不承担秒杀流量。

**可以引导面试官看**：`campus-gateway/src/main/resources/application.yaml` 的路由顺序、`campus-admin-service` 无 MyBatis/Redis 依赖、`docs/改造设计方案.md`。

---

## 2. 网关做了哪些事？怎么防止伪造身份绕过网关？

**回答要点**

网关过滤器链顺序：RequestId → CORS → Token 鉴权 → 角色预检 → 身份头清洗/注入 → 限流 → 路由。

- **Token 鉴权**：登录态在 Redis `login:token:{token}`，字段 `id / role / shopId / nickName / icon`，TTL 30 分钟，网关访问时滑动续期。
- **头清洗与注入**：客户端传入的 `X-User-*`、`X-Gateway-Token`、`X-Internal-Token`、`X-Request-Id` 一律先删掉，再按 Redis 身份注入；客户端无法通过“自报管理员头”提权。
- **纵深防御**：
  - 下游 `GatewayIdentityInterceptor` 校验 `X-Gateway-Token`（常数时间比较），校验失败连匿名只读接口也返回 401；
  - `/internal/**` 经网关直接 404，服务间调用走 `X-Internal-Token`；
  - 方法上还有 `@RequireRole` 做第二道角色校验。
- **限流**：Redis + Lua 滑动窗口（ZSET）原子执行，验证码/登录/秒杀/下单分别按 IP+手机号、IP、用户、用户限流，超限返回 429 + `Retry-After`。
- **RequestId**：网关生成或透传合法 `X-Request-Id`，下游 `RequestIdFilter` 写入 MDC 和响应头，日志带 `%X{requestId:-}`，跨服务可串联。
- **静态托管**：网关同源托管 `/portal/`，`EdgeWebFilter` 把无扩展名的 history 深链内部转发到 `/portal/index.html`。

**追问：中文昵称放 HTTP 头会乱码吗？**

会，这是我实际踩到并修掉的问题：HTTP 头按 ISO-8859-1 传输，`平台管理员` 经过 Netty 转发后变成 `?????`，前端右上角显示异常。修复方式是网关注入前对 `X-User-Name` / `X-User-Icon` 做 UTF-8 URL 编码（`AuthHeaders.encodeHeaderValue`），下游 `GatewayIdentityInterceptor` 解码还原，并补了单测 `urlEncodedChineseNickNameIsDecoded`。这样身份头只含 ASCII，同时兼容未编码的旧测试数据。

**可看代码**：`AuthGlobalFilter`、`RateLimitGlobalFilter`、`GatewayIdentityInterceptor`、`AuthHeaders`、`EdgeWebFilter`。

---

## 3. 秒杀怎么防超卖、防一人一单？消息丢了怎么办？

**回答要点**

链路：

```text
POST /voucher-order/seckill/{id}
→ 网关鉴权 + 5 次/秒/用户限流
→ seckill-service 校验元数据/时间窗（Redis 45s 缓存，回源 catalog）
→ RedisIdWorker 生成 orderId
→ seckill.lua 原子预检 + 扣 Redis 库存 + 记录一人一单
→ RabbitMQ 发 seckill.order.create（Publisher Confirm + mandatory Return，3s 超时）
   发送失败 → seckill_compensate.lua 回滚 Redis 库存和用户占位
→ order-service 消费：手工 ACK，按 orderId 幂等落 tb_order(channel=2)
→ 发 catalog.seckill.deduct
→ catalog-service 消费：tb_seckill_deduction 主键幂等 + 条件 UPDATE 扣 DB 库存
```

- **原子性**：库存判断、扣减、一人一单判断/记录都在一个 `seckill.lua` 里完成，Redis 单线程执行不会出现并发超卖。`sismember` 判断先于库存检查，避免重复用户继续消耗并发判断。
- **返回值约定**：`0` 成功、`1` 库存不足、`2` 重复下单、`-1` 库存缓存缺失触发懒预热。
- **可靠投递**：开启 Publisher Confirm 和 mandatory Return，超时或 nack/return 时执行补偿 Lua；补偿脚本本身按 orderId 幂等，避免重复回滚。
- **消费端幂等**：
  - order-service 以 `orderId` 唯一约束/先查后插保证只落一单，手工 ACK；
  - catalog-service 用 `tb_seckill_deduction` 主键做幂等表，再执行 `UPDATE ... SET stock = stock - n WHERE stock >= n` 的条件扣减，防 DB 超卖。
- **失败处理**：消费失败进入 DLQ（`order.seckill.create.dlq` / `catalog.seckill.deduct.dlq`）；内部故障注入端点仅验收时开启，需内部 token 直连，经网关 404。
- **如实说明边界**：秒杀单取消不在当前 MVP；极端窗口（Redis 已扣但补偿 Lua 自己失败、DLQ 再次失败、DB 库存为 0 进 DLQ 后 Redis/DB 漂移）不宣称强一致，需要告警或人工核对。当前没有 outbox 本地消息表，这是下一步可改进点。

**证据**：`docs/evidence/d5_d4_regression_report.txt`，19 PASS / 0 FAIL / 0 SKIP；单测 `SeckillServiceTest` 覆盖正常、库存不足、重复、补偿、MQ 失败等分支。

---

## 4. 普通订单的 Saga、状态机和超时取消怎么做？

**回答要点**

- **创建**：`POST /campus/orders` 带 `idempotencyKey` 幂等。先插 `status=0` 临时单，再调 catalog 内部接口 `/internal/catalog/stock/reserve` 预占库存，成功后回填 `status=10` 和明细快照；预占失败清理临时单并返回业务失败。
- **状态机**：`0 CREATING → 10 待接单 → 20 备餐中 → 30 已完成`，或 `10 → 40 已取消/已拒单`；终态不可逆。商家只能操作本档口订单，学生只能取消本人 `status=10` 的普通单，管理员只读审计。
- **超时取消**：`CAMPUS_MQ_ENABLED=true` 时，下单后向 `order.delay.queue` 发延迟消息；队列级 TTL 到期经 DLX 转入 `order.cancel.queue`，`OrderTimeoutListener` 条件更新订单为 40 并发布 `order.cancelled`，catalog 消费 `catalog.stock.release` 幂等回补库存。默认关闭 MQ 时由定时扫描兜底。
- **条件更新**：取消/接单/完成都用带当前状态条件的 UPDATE（例如 `WHERE id=? AND status=10`），所以“用户取消”和“超时取消”并发时只有一方成功，库存释放也有幂等表/幂等校验，不会重复回补。
- **对账**：`OrderMaintenanceScheduler` 扫描长时间停在 `status=0` 的悬挂订单，防止进程在预占库存后崩溃造成脏数据。
- **如实说明边界**：
  - 当前没有 `tb_order_outbox`，进程在“改库成功、发 MQ 失败”之间崩溃时依赖定时兜底/对账，不是严格事务消息；
  - 对账没有覆盖“catalog 有 RESERVED 预占但订单不存在”的孤儿扫描。

**追问：延迟队列 TTL 为什么踩坑？**

RabbitMQ 持久化队列的队列级 `x-message-ttl` 不能原地修改。开发验收时 order-service 用 8000ms TTL 重新声明，而 Broker 上已存在 900000ms 的持久化 `order.delay.queue`，触发 `PRECONDITION_FAILED`，超时取消不生效。定位过程：看 order 日志关键字 → 通过 RabbitMQ 管理 API 查队列参数和消息数 → 用 MySQL 核对消息都是验收订单 → 停栈、确认无业务消息后删除旧队列，再按目标 TTL 重启。这个经历可以讲“参数漂移如何排查、为什么不能带业务消息直接删队列”。

---

## 5. 多租户隔离怎么做到 fail-closed？

**回答要点**

- **身份来源**：`shopId` 由网关从 Redis 登录态注入，客户端不能自己填。
- **MyBatis-Plus 租户插件**：对带 `shop_id` 的表自动追加租户条件；`TenantContext` 在无上下文（NONE）时不是默认放开，而是抛异常 fail-closed。
- **接口层**：商家菜品/订单接口从 `UserHolder` 取 shopId 写入查询或更新条件；即使请求参数里传了别的 shopId 也不采信。
- **验证**：D2 回归里有商家 A 查/改商家 B 菜品的 403/空结果用例，D3 有商家跨店订单操作用例。
- **如实说明**：租户插件只覆盖配置进来的租户表；不在这份清单里的表必须显式按业务约束处理，避免“以为全局都隔离了”。

**证据**：`docs/evidence/d5_d2_regression_report.txt` 38 PASS / 0 FAIL / 3 SKIP。

---

## 6. 缓存一致性怎么做的？为什么用逻辑过期？

**回答要点**

- 菜品详情用 `cache:dish:{id}` **逻辑过期**：value 里带过期时间字段，读到过期数据时先返回旧值，再异步/受控重建缓存，避免热点 key 过期瞬间大量请求打 DB（缓存击穿）。
- **防穿透**：不存在的菜品写短 TTL 空值缓存，后续请求快速返回不存在。
- **写后一致性**：商家修改/上下架/删除菜品后延迟双删（先删缓存、更新 DB、延迟再删一次），降低并发读把旧值回写的概率。
- **如实说明**：延迟双删是最终一致、不是强一致；延迟时长和极端并发下的短暂脏读需要业务容忍。更严格方案可以是 binlog 订阅（Canal）或版本号，但个人项目没有继续堆组件。

**证据**：`DishCacheServiceTest`、`D2` 回归；README「核心实现 2」。

---

## 7. BFF 聚合看板怎么处理下游超时和宕机？

**回答要点**

- `admin-service` 不持有数据源，只做聚合：固定 3 线程池 + `RestTemplate` 并行请求 user/catalog/order 的 `/internal/*/stats`。
- 超时控制：单下游 connect 400ms / read 1200ms，整体聚合 2500ms。
- **部分降级**：任一域超时/异常时返回 `degraded=true`、`unavailable=["catalog"]`、`errors`，其余域数据保留；缺失字段返回 null/缺省而不是伪造 0，避免看板显示“0 订单”误导决策。
- **缓存**：成功结果 10s 短缓存；`?refresh=true` 绕过缓存强制回源；降级结果不写缓存，避免故障结论被缓存放大。
- **边界**：缓存是单实例进程内缓存，多实例不共享，需要一致性时应换 Redis；当前只做了聚合查询，没有管理端敏感写操作的二次确认/审计（P5 预留）。

**证据**：`docs/evidence/d5_verify_report.txt`（8 PASS）、`docs/evidence/d5_verify_degrade_report.txt`（停 catalog 后 2 PASS）。

---

## 8. 项目怎么测试和证明有效？

**回答要点**

| 层次 | 内容 | 证据 |
|---|---|---|
| 单元测试 | 109 用例（0 失败，3 个 legacy 旧手动脚本 `@Disabled`） | `docs/evidence/d5_mvn_test.log` |
| 接口回归 | D1–D5 经网关脚本共 128 PASS / 0 FAIL / 7 SKIP | `docs/evidence/d5_d*_report.txt`、`d5_verify_report.txt` |
| 浏览器 E2E | Playwright + 本机 Edge 冒烟 2 用例，覆盖深链刷新、学生下单/秒杀预览、商家接单完成、管理员看板/审计 | `docs/evidence/p0_e2e_smoke_report.txt` |
| 压测 | 并发 10 × 100 请求，3 场景 0 错误：缓存命中约 295 QPS、列表 DB 分页约 246 QPS、秒杀预览约 318 QPS（P95 40–55ms） | `docs/evidence/d5_benchmark_report.txt` |
| 部署实测 | Docker Compose `app` profile 10 容器，默认 JRE8 与本地 JRE17 均实测，E2E 2/2 通过 | `docs/evidence/p1_docker_*_report.txt` |
| CI | GitHub Actions：Java 8 `mvn test` + Node 20 `npm ci && npm run build` | `.github/workflows/ci.yml` |

- 验收脚本只清理自己创建的限流键/临时 fixture，不 `FLUSH` Redis，不触碰种子秒杀券和旧 stream。
- **如实说明**：压测是小规模演示采样，不代表生产容量上限；E2E 是冒烟级，不是全量 UI 回归。Docker 实测先以本地 JRE17 基镜像完成 10 容器验证，随后拉取默认 `eclipse-temurin:8-jre` 复测通过（容器内 OpenJDK 1.8.0_514，E2E 2/2），证据见 `docs/evidence/p1_docker_jre8_report.txt`。

---

## 9. 如果让你继续优化，优先做什么？

按“投入产出 + 面试可讲性”排序：

1. **订单 Outbox 本地消息表**：解决“改库成功但 MQ 发送失败”的事务一致缺口；配合定时投递/去重。
2. **接口文档**：接入 Swagger/Knife4j 或 OpenAPI，便于面试官直接查看接口与模型。
3. **对账补全**：增加“catalog 有 RESERVED 但订单不存在”的孤儿扫描与报表。
4. **可观测性**：目前 RequestId 已贯穿日志，下一步可加指标（Micrometer）和告警；Prometheus/Grafana 不必一开始就堆。
5. **缓存/秒杀一致性**：评估秒杀取消、outbox、DLQ 告警或定时校准 Redis/DB 库存。

**明确不做的方向**：为了简历堆 Nacos/K8s/全套监控而缺少实测证据；或者把未经验证的“高并发强一致”写成结论。

---

## 10. 面试官常见追问速答

- **为什么用 RabbitMQ 延迟队列而不是只用定时任务？** 延迟队列按订单粒度触发，实时性更好、扫描压力小；定时扫描保留作兜底（MQ 关闭或消息异常时仍能收敛）。
- **为什么秒杀先扣 Redis 库存再落库？** 把高并发拦截在 Redis+Lua，避免请求直接打 MySQL；消息队列削峰，消费端幂等落单和扣 DB 库存。代价是最终一致和补偿逻辑复杂度。
- **Redis 挂了秒杀会怎样？** 预检无法完成会快速失败，不会绕过 Redis 去打 DB；需要限流/降级/熔断策略配合，目前项目没有做 Redis 高可用集群。
- **为什么 admin-service 不直接查三个库？** 保持数据归属边界，BFF 只通过内部接口聚合；这样域服务可以独立演进，也方便单独做超时降级。
- **网关是瓶颈吗？** 当前是单实例无状态网关，可水平扩展；限流/登录态都在 Redis。项目没有做网关集群压测，不宣称容量结论。
- **为什么使用 Java 8 / Spring Boot 2.3？** 项目起点和本机环境是 JDK 8，保持与黑马点评原技术栈兼容；Spring Cloud Gateway + Hoxton 已足够展示网关/微服务拆分，后续可升级到更高版本。
- **这个项目哪些地方是“简化”的？** 无 Nacos 在线实测、无 K8s、无生产级监控、无 outbox、无图片上传、E2E 冒烟级、部分边界需人工核对 —— 主动说出来比被问出来好。
