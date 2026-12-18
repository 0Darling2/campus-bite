# 校园食刻 · 分布式校园点餐平台

> 面向高校场景的点餐平台个人项目：以 **Spring Cloud Gateway 统一网关 + 按业务域拆分微服务 + Redis/RabbitMQ 分布式链路 + Vue 3 三端前端** 为核心，展示 Java 后端设计、分布式一致性与工程化落地能力。

**技术栈**：Java 8 · Spring Boot 2.3.12 · Spring Cloud Hoxton.SR12 · Spring Cloud Gateway · MyBatis-Plus 3.4.3 · MySQL 8（多 schema）· Redis · RabbitMQ · Docker Compose · Vue 3 + TypeScript + Vite + Pinia

---

## 项目简介

本项目在单体点餐系统（黑马点评）基础上，以 **Strangler（绞杀者）渐进迁移** 的方式完成服务拆分：

- 先建设统一网关，集中处理鉴权、角色预检、限流、CORS、RequestId 和静态门户托管；
- 再按业务域拆分 `user / catalog / order / seckill / admin` 服务，`legacy` 仅作为未迁出旧接口的过渡单体；
- 保留并打通三类核心分布式场景：**普通下单 Saga**、**高并发秒杀最终一致链路**、**商家租户隔离与缓存一致性**；
- 管理端采用 BFF 聚合多域统计，并实现下游超时/宕机的部分降级；
- 前端提供学生 H5、商家工作台、管理员后台三端 MVP，由网关同源托管；
- 所有阶段均有可复现验收脚本、单元测试和实测证据落盘。

> 项目定位是 **Java 后端能力展示**。仓库中的 `agent-service`（Python AI V1）与旧 AI 写工具仅作为历史兼容保留，不属于主链路，详见文末「历史模块与文档」。

---

## 核心亮点

1. **统一网关与渐进式拆分**：Token 鉴权、角色预检、Redis+Lua 滑动窗口限流、身份头清洗注入、CORS、RequestId 全链透传；网关路由可回退到 legacy，迁移期风险可控。
2. **秒杀最终一致链路**：Redis+Lua 原子预检与一人一单 → RabbitMQ Publisher Confirm/Return → 发送失败补偿 Lua → 消费端手动 ACK、主键幂等表、条件更新防超卖、DLQ 重试。
3. **订单 Saga 与状态机**：库存预占 → 落单 → 失败释放；学生取消、商家拒单/接单/完成、管理员审计；RabbitMQ 延迟队列（TTL+DLX）触发超时取消，定时扫描兜底与 `status=0` 对账。
4. **租户隔离 fail-closed**：MyBatis-Plus 租户插件在无租户上下文时拒绝访问租户表；网关清洗并注入身份头，下游校验网关密钥与内部 token，商家只能看到自己档口数据。
5. **缓存一致性**：菜品详情逻辑过期缓存、空值防穿透、商家修改后的延迟双删；管理端看板短 TTL 缓存 + `refresh` 强制回源。
6. **BFF 部分降级**：admin-service 并行聚合三域统计，单域超时/异常时返回 `degraded=true` 与 `unavailable`，不伪造 0、不缓存降级结果。
7. **三端闭环 + 自动化验证**：Vue 3 学生 H5 / 商家 / 管理员前端；133 个单元测试、D1–D5 网关验收 128 项 PASS、Playwright 浏览器 E2E、Docker Compose 10 容器实测。

---

## 界面预览

> 以下截图均来自真实运行的页面，由 `campus-web/scripts/capture-readme.mjs`（`npm.cmd run screenshots`）经 Playwright 驱动 Edge 截取。种子菜品数据没有图片字段，菜品在界面中以文字/表格展示，**未合成或伪造图片**。

| 学生 H5 · 档口列表 | 学生 H5 · 选菜弹层 |
|---|---|
| <img src="docs/images/student-stalls.png" width="280" alt="学生端-档口列表"> | <img src="docs/images/student-dish-popup.png" width="280" alt="学生端-菜品弹层"> |

**商家工作台 · 菜品管理**

<img src="docs/images/merchant-dishes.png" width="760" alt="商家端-菜品管理">

**管理员后台 · 平台数据看板（BFF 聚合）**

<img src="docs/images/admin-overview.png" width="760" alt="管理端-平台数据看板">

---

## 架构总览

```mermaid
flowchart TB
    Client["浏览器：学生 H5 / 商家工作台 / 管理员后台<br/>Vue 3 + TS + Vite，由网关 /portal/ 同源托管"] --> GW["campus-gateway :8080（8080 被占用时可用 18080）<br/>RequestId → CORS → Token 鉴权 → 身份头清洗注入 → 角色预检 → 限流 → 路由"]
    GW --> USER["campus-user-service :8081<br/>账号 / 登录 / 签到 / 商家绑定"]
    GW --> CATALOG["campus-catalog-service :8082<br/>档口 / 菜品 / 分类 / 评价 / 库存预占与扣减"]
    GW --> ORDER["campus-order-service :8083<br/>普通订单 Saga / 状态机 / 秒杀落单"]
    GW --> SECKILL["campus-seckill-service :8084<br/>Lua 预检 / MQ 投递与补偿"]
    GW --> ADMIN["campus-admin-service :8085<br/>管理端 BFF 聚合看板"]
    GW --> LEGACY["campus-legacy :8090<br/>过渡兼容旧接口"]
    USER -->|内部调用 + X-Internal-Token| CATALOG
    ORDER -->|库存预占 / 释放| CATALOG
    SECKILL -->|seckill.order.create| MQ[(RabbitMQ)]
    MQ -->|order.seckill.create| ORDER
    ORDER -->|catalog.seckill.deduct / order.cancelled| MQ
    MQ -->|消费扣减 / 释放库存| CATALOG
    USER --> MYSQL[(MySQL 8 多 schema)]
    CATALOG --> MYSQL
    ORDER --> MYSQL
    GW --> REDIS[(Redis)]
    SECKILL --> REDIS
    CATALOG --> REDIS
```

### 服务与端口

| 服务 | 端口 | 职责 | 数据归属 |
|---|---:|---|---|
| `campus-gateway` | 8080（本机测试用 18080） | 统一鉴权、限流、CORS、身份注入、RequestId、路由、`/portal/` 静态托管与 SPA 深链回退 | 无业务库 |
| `campus-user-service` | 8081 | 验证码/登录/登出、个人信息、签到、管理员绑定/解绑商家、用户统计 | `campus_user` |
| `campus-catalog-service` | 8082 | 档口/菜品/分类/套餐/评价读接口、商家菜品管理、库存预占/释放、秒杀 DB 扣减 | `campus_catalog` |
| `campus-order-service` | 8083 | 普通订单 Saga、学生/商家/管理员订单接口、超时取消、对账、秒杀落单消费者 | `campus_order` |
| `campus-seckill-service` | 8084 | 秒杀资格校验、Redis+Lua 原子预检、可靠投递与发送失败补偿 | 无业务库（Redis + RabbitMQ） |
| `campus-admin-service` | 8085 | 管理端 BFF：并行聚合三域统计、超时降级、短缓存 | 无业务库 |
| `campus-legacy` | 8090 | 过渡单体，只保留尚未迁出的旧接口；旧秒杀入口已下线 | 旧库表（D1/D4 回归对象） |
| `agent-service` | 8000 | 历史 Python AI V1，非主链路，`start-dev.bat` 不启动 | 无业务库 |

**中间件**：MySQL 8（分 schema）、Redis（缓存/令牌/限流/秒杀库存）、RabbitMQ（延迟队列、秒杀落单、库存释放事件与 DLQ）。

**边界约定**：

- `/internal/**` 只允许服务间直连并携带 `X-Internal-Token`；经网关访问 `/internal/**` 一律 404；
- 下游服务校验网关密钥 `CAMPUS_GATEWAY_TOKEN` 与注入的 `X-User-*` 身份头，防止绕过网关伪造身份；
- 前端只访问网关同源地址，不直连任何下游端口。

---

## 核心实现

### 1. 网关与安全底座（D1）

- 全局过滤器顺序：`RequestId` → CORS → Token 鉴权（Redis `login:token:*`）→ 角色预检 → 身份头清洗/注入 → 限流 → 路由；支持角色 `0 学生 / 1 商家 / 2 管理员`。
- 限流基于 Redis + Lua 滑动窗口（ZSET）：验证码 `5 次/60s/(IP+手机号)`、登录 `10 次/60s/IP`、秒杀 `5 次/1s/用户`、下单 `20 次/60s/用户`；超限返回 429 + `Retry-After`。
- 统一 `Result` 响应包络与异常处理；dev 环境 `/user/code` 可回显验证码（`CAMPUS_DEV_RETURN_CODE=true`，方便演示时前端自动回填），**生产必须关闭**；登录成功时用 Lua 原子 compare-and-delete 删除 `login:code:{phone}`，同一验证码不能复用（需重新获取）。
- 路径规范化：网关三个入口过滤器与 `RoleAuthInterceptor` 统一调用 `RequestPaths.normalize`，拒绝含 `;`（矩阵参数 `/merchant;x/...`）、`.`/`..`、反斜杠、控制字符或编码分隔符的路径并返回 400，防止“网关按原始 URI 判角色、Spring 去矩阵参数后路由到商家接口”的越权；商家菜品管理控制器额外标注 `@RequireRole(1)` 作为纵深防御。
- `/portal/**` 由网关托管 Vue 3 生产构建；`EdgeWebFilter` 将无扩展名的 history 深链内部转发到 `/portal/index.html`，`/`、`/portal/` 302 到 `/portal/index.html`。

### 2. 用户与目录服务（D2）

- `campus_user` 与 `campus_catalog` 独立 schema，禁止跨服务直连他域业务表；跨域读取走 `/internal/**`。
- **租户隔离**：MyBatis-Plus 租户插件覆盖 `tb_dish` 等带 `shop_id` 的表，`TenantContext=NONE` 时 fail-closed 抛异常；商家接口强制写入当前商家的 `shop_id`，商家 A 无法查询/修改商家 B 的菜品。
- **缓存**：`cache:dish:{id}` 逻辑过期缓存 + 空值缓存防穿透 + 更新后的延迟双删；菜品下架/删除后学生端返回不存在或已下架。
- 分类、档口列表/详情、菜品详情 `DishDetailVO`、热门评价作者昵称补齐（catalog 内部调用 user 批量脱敏接口）。

### 3. 订单服务：Saga + 状态机 + 对账（D3）

- 普通下单链路：`POST /campus/orders` 按 `idempotencyKey` 幂等创建订单（`status=0` 临时单）→ 调 catalog `/internal/catalog/stock/reserve` 预占库存 → 回填 `status=10` 与明细快照；预占失败清理临时单并返回业务失败。
- 订单状态：

  | 状态 | 含义 | 允许流转 |
  |---:|---|---|
  | 0 | CREATING（内部临时态，待对账） | → 10 / 40 |
  | 10 | 待接单 | → 20 接单 / 40 取消或拒单 / 超时取消 |
  | 20 | 备餐中 | → 30 完成；不可取消 |
  | 30 | 已完成 | 终态 |
  | 40 | 已取消/已拒单 | 终态（库存回补幂等） |

- 租户隔离：商家只能查看/操作本档口订单；学生只能查看/取消本人订单；管理员只读审计全平台订单。
- **超时取消**：`CAMPUS_MQ_ENABLED=true` 时，下单后向 `order.delay.queue` 发延迟消息，队列级 TTL 到期经 DLX 转入 `order.cancel.queue`，由 `OrderTimeoutListener` 条件更新状态并发布 `order.cancelled`，catalog 消费 `catalog.stock.release` 幂等回补库存；默认 `CAMPUS_MQ_ENABLED=false` 时由定时扫描任务兜底。
- `OrderMaintenanceScheduler` 处理 `status=0` 悬挂订单对账；当前未做“catalog 有 RESERVED 预占但订单不存在”的孤儿扫描。
- 验收：`scripts/verify_d3.py --mq` 覆盖 O1–O10、并发抢最后一份库存、重复释放、手动取消与超时竞争、安全边界，共 **27 PASS / 0 FAIL / 2 SKIP**。

### 4. 秒杀链路：Lua → MQ → order → catalog（D4）

```text
POST /voucher-order/seckill/{id}
  → 网关鉴权 + 5次/秒/用户限流 + 学生角色校验
  → seckill-service：元数据校验/时间窗（Redis seckill:meta:{id} 45s 缓存，回源 catalog）
  → RedisIdWorker 生成 orderId
  → seckill.lua 原子预检（一人一单 + 库存扣减）
  → 发送 campus.order / seckill.order.create
      （Publisher Confirm + mandatory Return，超时 3s：
        明确失败 nack/Return/发送异常 → seckill_compensate.lua 回滚 Redis，返回“系统繁忙”；
        Confirm 超时/等待中断 → 结果未知，保留预扣并写 seckill:pending:{orderId}，返回 orderId，
        由 SeckillPendingReconciler 宽限 60s 后向 order-service 查单：已落库则清记录，确认不存在才回补）
  → order-service 消费：手工 ACK，幂等落 tb_order(channel=2) + 明细
  → 发布 catalog.seckill.deduct
  → catalog-service 消费：主键幂等表 tb_seckill_deduction + 条件 UPDATE 扣 DB 库存
```

- `seckill.lua` 返回：`0` 成功、`1` 库存不足、`2` 重复下单、`-1` 库存缓存缺失（触发懒预热）；`sismember` 判断先于库存检查，避免重复用户消耗并发判断。
- 消费失败进入 `order.seckill.create.dlq` / `catalog.seckill.deduct.dlq` 重试；手工 ACK 避免消息丢失；重复投递同一 orderId 仅落一单、扣一次库存。
- 旧单体 `VoucherOrderController`、`SeckillVoucherListener` 已删除，`tb_voucher_order` 停写；“我的订单”统一读 `tb_order`；legacy 旧秒杀入口返回 404。
- 内部故障注入端点默认关闭（`CAMPUS_SECKILL_TEST_ENDPOINT_ENABLED=true` 仅验收时开启），需 `X-Internal-Token` 直连，经网关 404。
- **可靠投递判定**：`DeliveryOutcome` 区分 `DELIVERED / FAILED / UNKNOWN`；只有确认失败才立即回补 Redis，Confirm 超时等未知结果不立即回滚，而是走待对账（`SeckillPendingReconciler` + `OrderStatusClient` 调 `/internal/order/{orderId}/exists`），避免“消息已入队 + Redis 已回补”导致消息随后落单造成超卖/重复抢。
- **边界**：秒杀单取消不在当前 MVP；极端窗口（补偿 Lua 自身失败、待对账补偿失败、DLQ 再次失败、DB 库存为 0 进入 DLQ 后的 Redis/DB 漂移）不宣称强一致，需要告警/人工核对。
- 验收：`scripts/verify_d4.py` 共 **19 PASS / 0 FAIL / 0 SKIP**。

### 5. 管理端 BFF 与全链观测（D5）

- `campus-admin-service` 无 DataSource/MyBatis/Redis，只做聚合：
  - `RestTemplate` + 固定 3 线程池并行调用 user/catalog/order 的 `/internal/*/stats`；
  - 单下游 connect `400ms` / read `1200ms`，整体聚合超时 `2500ms`；
  - 成功结果短 TTL 缓存（默认 10s），`?refresh=true` 绕过缓存强制回源；
  - 任一域失败返回 `degraded=true`、`unavailable=[域]`、`errors`，其余域数据保留，缺失字段不伪造 0，降级结果不写缓存。
- 仅管理员可访问 `/admin/overview`（网关角色预检 + 下游 `@RequireRole(2)` 纵深）。
- **全链 RequestId**：网关生成/透传合法 `X-Request-Id` 并回写响应头；`campus-common` 公共 `RequestIdFilter` 写入 MDC、回写响应头并 finally 清理；各服务日志格式带 `%X{requestId:-}`。
- 验收：`verify_d5.py` 主验收 **8 PASS / 0 FAIL / 0 SKIP**；停 catalog 的降级验收 **2 PASS / 0 FAIL / 0 SKIP**。

### 6. 三端前端（`campus-web/`）

- Vue 3 `<script setup>` + TypeScript + Vite 6 + Pinia + Vue Router 4；学生 H5 使用 Vant 4，商家/管理员后台使用 Element Plus 2。
- Axios 拦截器统一携带 token 与 `X-Request-Id`、解包 `Result`；使用 `json-bigint` 将 19 位雪花订单号按字符串解析，避免 JS 精度丢失。
- 学生 H5：档口分类/搜索、菜品弹层购物车 + 备注 + 幂等键下单、秒杀预览/抢购、我的订单/取消（秒杀单不可取消）。
- 商家工作台：菜品分页/新增/编辑/上下架/删除；订单分页/状态筛选/接单/拒单/完成（租户隔离由后端强制）。
- 管理员后台：BFF 看板（按域展示、`cache/generatedAt/degraded/unavailable`、刷新/强制刷新）、商家绑定/解绑、菜品/订单只读审计。
- 生产构建 `VITE_BASE_PATH=/portal/` 部署到网关 `static/portal/`；根目录 `portal/` 保持同步；旧三标签静态 portal 归档到 `docs/legacy/portal_d5_legacy.html`。
- Playwright + 本机 Edge（不下载浏览器）E2E 冒烟：访问网关托管 portal，覆盖深链刷新、学生下单/秒杀预览、商家接单完成、管理员看板/审计，并断言无 JS 异常/失败请求/控制台错误。**2 PASS**。
- 已知边界：MVP 范围，暂无 ECharts 图表、秒杀倒计时/订单轮询、商家入驻/图片上传、D6 AI 导购页；E2E 为冒烟级。

### 7. 工程化与 Docker

- `start-dev.bat` / `stop-dev.bat`（调用 `scripts/start-dev.ps1` / `stop-dev.ps1`）：检查 JDK 8/MySQL/Redis/端口占用，自动复用或启动 RabbitMQ、7 个后端服务与 Vite 前端，日志写入 `logs/`，PID 写入 `logs/pids.json`；8080 被占用时自动改用 18080。脚本支持 `-JavaHome`、`-RabbitHome`、`-Offline` 等参数与环境变量覆盖，不依赖固定绝对路径。
- 仓库自带 Maven Wrapper（`mvnw` / `mvnw.cmd`，Maven 3.9.9），首次构建可自动下载 Maven，不要求系统预装。
- 验收脚本使用 Python 标准库（D4/D5 额外调用 mysql CLI；D4 创建并在 finally 清理 `900*` 临时 fixture），不 FLUSH Redis，只清理自建限流键/令牌键/临时菜品与 D4 临时 fixture；种子秒杀券 `1/3/11` 与旧 `stream.orders` 不触碰。
- Docker Compose `app` profile：7 个应用镜像 + MySQL/Redis/RabbitMQ 共 10 容器；`Dockerfile.app` 默认 `eclipse-temurin:8-jre`。首次实测因 Docker Hub 拉取超时改用 `APP_BASE_IMAGE=eclipse-temurin:17-jre`；随后拉取 `eclipse-temurin:8-jre` 并**按默认配置复测通过**（容器内 OpenJDK 1.8.0_514，E2E 2/2）。
- 实测修复：legacy 启动时预热容错（全新旧库缺表不阻塞启动）、legacy `RedissonConfig` 读取 `spring.redis.host/port` 适配容器网络、compose legacy 使用 `campus_catalog` 兼容全新初始化。

---

## 自动化验证与实测结果

> 所有结果均落盘在 `docs/evidence/`，可复查。

| 项目 | 结果 | 证据 |
|---|---|---|
| 全量单测 `mvn test`（JDK8） | **133 用例，0 失败，3 跳过**（common 24 / gateway 11 / user 9 / catalog 24 / order 20 / seckill 21 / admin 4 / legacy 20，其中 legacy 3 个旧手动脚本 `@Disabled`） | `docs/evidence/d5_mvn_test.log` |
| D1 网关/鉴权/限流/安全回归 | **36 PASS / 0 FAIL / 2 SKIP** | `docs/evidence/d5_d1_regression_report.txt` |
| D2 用户/目录/租户/缓存回归 | **38 PASS / 0 FAIL / 3 SKIP** | `docs/evidence/d5_d2_regression_report.txt` |
| D3 订单 + RabbitMQ 延迟队列回归（`--mq`） | **27 PASS / 0 FAIL / 2 SKIP** | `docs/evidence/d5_d3_regression_report.txt` |
| D4 秒杀三服务链路回归 | **19 PASS / 0 FAIL / 0 SKIP** | `docs/evidence/d5_d4_regression_report.txt` |
| D5 主验收（portal/三角色/内部统计/overview 缓存/RequestId/安全） | **8 PASS / 0 FAIL / 0 SKIP** | `docs/evidence/d5_verify_report.txt` |
| D5 下游宕机部分降级（停 catalog） | **2 PASS / 0 FAIL / 0 SKIP** | `docs/evidence/d5_verify_degrade_report.txt` |
| P0 Playwright 真实浏览器 E2E 冒烟 | **2 PASS / 0 FAIL** | `docs/evidence/p0_e2e_smoke_report.txt` |
| 经网关压测（并发 10 × 100 请求，3 场景） | 档口详情缓存命中 **294.7 QPS / P95 46.6ms**；档口列表 DB 分页 **245.7 QPS / P95 54.2ms**；秒杀只读预览 **318.2 QPS / P95 40.8ms**；**0 错误** | `docs/evidence/d5_benchmark_report.txt` |
| P1 Docker `app` profile 实测 | 10 容器启动，网关 portal/深链/登录、legacy 读接口、浏览器 E2E 2/2 通过（初次使用本地 **JRE17** 替代；默认 **JRE8** 镜像已补测通过） | `docs/evidence/p1_docker_app_profile_report.txt`、`docs/evidence/p1_docker_e2e_report.txt`、`docs/evidence/p1_docker_jre8_report.txt` |

- D1–D5 网关验收合计：**128 PASS / 0 FAIL / 7 SKIP**（SKIP 为复用单测覆盖或当前阶段不适用项，报告内有说明）。
- 压测为短时小规模演示采样，受本机资源与其他进程影响，仅用于证明经网关执行链路可用，不代表容量上限。

---

## 快速开始

> 仓库提供两条启动路线：**方式 A（推荐给外部使用者，Windows / macOS / Linux 通用）** 只依赖 Docker 与 JDK 8；**方式 B（Windows 本地开发脚本）** 适合本机调试，需要本机 MySQL/Redis/RabbitMQ，所有路径都可通过参数或环境变量覆盖。仓库自带 Maven Wrapper（`mvnw` / `mvnw.cmd`），**不需要系统预装 Maven**。

### 方式 A：Docker Compose 一键启动（推荐，跨平台）

**前置条件**：已安装 Docker Desktop / Docker Engine（含 Compose v2）与 JDK 8。不需要本机安装或启动 MySQL、Redis、RabbitMQ，也不需要 Node.js（前端生产构建已随仓库 `portal/` 提供）。

```powershell
# 1) 在仓库根目录生成 7 个服务 jar（首次运行会下载 Maven 与项目依赖，保持联网）
.\mvnw.cmd -DskipTests package          # Windows PowerShell / CMD

# macOS / Linux 使用：
# ./mvnw -DskipTests package

# 2) 启动全套：7 个应用 + MySQL + Redis + RabbitMQ（共 10 个容器）
cd infra
docker compose --profile app up -d --build
```

等待容器启动完成（约 30–60 秒）后访问：

| 入口 | 地址 |
|---|---|
| 统一门户（学生 H5 / 商家工作台 / 管理员后台） | `http://127.0.0.1:8080/portal/index.html` |
| RabbitMQ 管理界面 | `http://127.0.0.1:15672`（默认 `campus` / `campus_dev_password`） |

- 8080 被占用时：PowerShell 执行 `$env:GATEWAY_PORT = '18080'; docker compose --profile app up -d --build`，访问 `http://127.0.0.1:18080/portal/index.html`；Linux/macOS 用 `GATEWAY_PORT=18080 docker compose --profile app up -d --build`。
- 首次构建会拉取基础镜像（默认 `eclipse-temurin:8-jre`、`mysql:8.0`、`redis:6.2`、`rabbitmq:3.9-management`）；Docker Hub 访问慢时请先配置镜像加速或代理。
- MySQL 初始化脚本 `infra/mysql/init/*.sql` 会在 MySQL 容器首次启动时自动执行，无需手动导入。
- compose 将 MySQL/Redis/RabbitMQ 映射到宿主机 `13306/16379/5672/15672`；若本机已有 RabbitMQ 占用 5672，请先停止本机 RabbitMQ。
- 停止：`cd infra && docker compose --profile app down`（**不要加 `-v`**，避免删除数据库/Redis/RabbitMQ 数据卷）。

### 方式 B：Windows 本地开发脚本（日常调试）

适合已在 Windows 安装 JDK 8、Node.js、MySQL、Redis、RabbitMQ 的开发者；脚本按顺序拉起后端服务与 Vite 开发服务器。

**前置条件**（路径均支持覆盖，不要求固定目录）：

- JDK 8：脚本按 `-JavaHome` → `CAMPUS_JAVA_HOME` → `JAVA_HOME` → `C:\Program Files\Java\jdk1.8.0_181` 顺序查找
- Node.js（含 `npm.cmd`）；Maven 可不装（脚本优先使用仓库自带 `mvnw.cmd`）
- MySQL(3306) 与 Redis(6379) 已启动，且已导入 `infra/mysql/init/*.sql`（首次初始化命令见下方「手动启动」第 1 步）
- RabbitMQ：优先**复用已监听 5672 的本机实例**；否则用 `-RabbitHome` 或环境变量 `CAMPUS_RABBIT_HOME` 指定便携版目录（需包含 `start-rabbitmq.bat`、`erl-*` 和 `erts-*/bin/epmd.exe`）
- 环境变量 `DB_PASSWORD` 可提前设置；未设置时脚本会安全提示输入一次，**只在当前进程内存中使用，不写文件、不打印明文**

```powershell
# 项目根目录执行（或直接双击 start-dev.bat）
.\start-dev.bat

# 停止脚本启动的全部服务（只按 logs\pids.json 记录停止，不碰已有 RabbitMQ 等非脚本启动的进程）
.\stop-dev.bat
```

脚本流程：检查 JDK/MySQL/Redis/端口 → 缺失 jar 时自动执行 `mvnw.cmd -DskipTests package`（默认在线；加 `-Offline` 才使用 `-o` 离线模式）→ `campus-web/node_modules` 缺失时自动 `npm.cmd install` → 复用或启动 RabbitMQ → catalog/order（`CAMPUS_MQ_ENABLED=true`）→ user/seckill/admin/legacy/gateway → Vite 前端 → 等待端口就绪。

可选参数：`-SkipRabbit`、`-SkipFrontend`、`-GatewayPort 18080`、`-JavaHome "D:\jdk8"`、`-RabbitHome "D:\RabbitMQ"`、`-Offline`。

启动后入口：

| 入口 | 地址 |
|---|---|
| 统一门户（网关托管生产构建，三端） | `http://127.0.0.1:18080/portal/index.html`（网关为 8080 时用 8080） |
| 开发前端（Vite HMR） | `http://127.0.0.1:5173/login` |
| RabbitMQ 管理界面 | `http://127.0.0.1:15672`（默认 guest/guest，或使用本机已有 RabbitMQ 的账号） |

**演示账号**（种子数据，Docker 与本地启动通用）：

- 学生：`13800138002`
- 商家 A（档口 1）：`13900000001`；商家 B（档口 2）：`13900000002`
- 管理员：`13900000000`

开发环境验证码由 `/user/code` 回显并自动回填；生产必须设置 `CAMPUS_DEV_RETURN_CODE=false`。

### 手动启动（JDK 8）

```bash
# 1) 初始化数据库（首次，按顺序；campus_db 旧库仍需存在给 legacy 用）
mysql -u root -p --default-character-set=utf8mb4 < infra/mysql/init/00_init_databases.sql
mysql -u root -p --default-character-set=utf8mb4 < infra/mysql/init/10_campus_user.sql
mysql -u root -p --default-character-set=utf8mb4 < infra/mysql/init/20_campus_catalog.sql
mysql -u root -p --default-character-set=utf8mb4 < infra/mysql/init/25_campus_catalog_stock_reservation.sql
mysql -u root -p --default-character-set=utf8mb4 < infra/mysql/init/26_campus_catalog_seckill_deduction.sql
mysql -u root -p --default-character-set=utf8mb4 < infra/mysql/init/30_campus_order.sql

# 2) 构建并运行单测（首次联网下载依赖；依赖已缓存后可加 -o 离线运行）
mvn test
mvn -DskipTests package
# 未安装 Maven 时可用仓库自带 Wrapper：.\mvnw.cmd test（Windows）或 ./mvnw test（macOS/Linux）

# 3) 启动服务（默认仅监听 127.0.0.1；JDK 8 无需 --add-opens）
java -jar campus-user-service/target/campus-user-service-0.0.1-SNAPSHOT.jar
java -jar campus-catalog-service/target/campus-catalog-service-0.0.1-SNAPSHOT.jar
java -jar campus-order-service/target/campus-order-service-0.0.1-SNAPSHOT.jar
java -jar campus-seckill-service/target/campus-seckill-service-0.0.1-SNAPSHOT.jar
java -jar campus-admin-service/target/campus-admin-service-0.0.1-SNAPSHOT.jar
java -jar campus-legacy/target/campus-legacy-0.0.1-SNAPSHOT.jar     # D1/D4 回归需要
java -jar campus-gateway/target/campus-gateway-0.0.1-SNAPSHOT.jar   # 默认 :8080
# 8080 被占用：GATEWAY_PORT=18080 java -jar campus-gateway/target/campus-gateway-0.0.1-SNAPSHOT.jar
```

**D3/D4 验收环境（短超时 + RabbitMQ）**：

```bash
# catalog
CAMPUS_MQ_ENABLED=true java -jar campus-catalog-service/target/campus-catalog-service-0.0.1-SNAPSHOT.jar

# order（8 秒超时、延迟队列 8 秒 TTL、关闭定时兜底）
CAMPUS_MQ_ENABLED=true \
CAMPUS_ORDER_TIMEOUT_SECONDS=8 \
CAMPUS_ORDER_TIMEOUT_SCAN_MS=500 \
CAMPUS_ORDER_RECONCILE_SECONDS=2 \
CAMPUS_ORDER_RECONCILE_SCAN_MS=1000 \
CAMPUS_ORDER_DELAY_TTL_MS=8000 \
CAMPUS_ORDER_SCHEDULER_ENABLED=false \
java -jar campus-order-service/target/campus-order-service-0.0.1-SNAPSHOT.jar

# seckill（仅 D4 故障注入验收开启，生产默认 false）
CAMPUS_SECKILL_TEST_ENDPOINT_ENABLED=true java -jar campus-seckill-service/target/campus-seckill-service-0.0.1-SNAPSHOT.jar
```

> **RabbitMQ 队列 TTL 注意**：`order.delay.queue` 是持久化队列，`x-message-ttl` 不能原地修改。默认栈使用 `900000`（15 分钟），D3 `--mq` 验收使用 `8000`（8 秒）。在两种配置间切换前先停栈，确认队列内无业务消息后删除旧 `order.delay.queue`，再用目标 TTL 启动，否则 order-service 声明队列会报 `PRECONDITION_FAILED`。恢复默认栈后该队列应为 `900000`。

### 验收脚本（均经网关）

```bash
# D5 主验收 / 降级验收（降级需先停 catalog，验收后重启恢复）
python scripts/verify_d5.py --gateway http://127.0.0.1:18080 --report docs/evidence/d5_verify_report.txt
python scripts/verify_d5.py --mode degraded --degraded-domain catalog --gateway http://127.0.0.1:18080 \
  --report docs/evidence/d5_verify_degrade_report.txt

# D4 / D3（--mq）/ D2 / D1 回归
python scripts/verify_d4.py --gateway http://127.0.0.1:18080 --report docs/evidence/d5_d4_regression_report.txt
python scripts/verify_d3.py --gateway http://127.0.0.1:18080 --mq --report docs/evidence/d5_d3_regression_report.txt
python scripts/verify_d2.py --gateway http://127.0.0.1:18080 --report docs/evidence/d5_d2_regression_report.txt
python scripts/verify_d1.py --gateway http://127.0.0.1:18080 --legacy http://127.0.0.1:8090 \
  --report docs/evidence/d5_d1_regression_report.txt

# 经网关压测（先登录取学生 token）
python benchmark/bench.py --base http://127.0.0.1:18080 --concurrency 10 --requests 100 --token <学生token>

# Playwright 浏览器 E2E 冒烟（默认访问网关 18080，可用 E2E_BASE_URL 覆盖，如 http://127.0.0.1:8080）
cd campus-web
npm.cmd run e2e
```

> 说明：上述脚本默认网关是 `18080`（作者本机 8080 被占用）；如果你用方式 A 的默认 8080，请把 `--gateway` 和 `E2E_BASE_URL` 改为 `8080`。验收脚本除 Python 标准库外，D4/D5 的部分检查还会调用本机 `mysql` CLI；D3 验收订单会保留在 `campus_order.tb_order`（`remark` 以 `verify_d3` 开头）作为审计记录；D4 临时秒杀券 `9001/9002/9003/9004/9006/9008` 及测试数据在脚本 finally 中清理；E2E 会保留 `remark` 以 `e2e-smoke-` 开头的测试订单。

### Docker Compose 细节

```powershell
cd infra

# 仅中间件（MySQL 13306 / Redis 16379 / RabbitMQ 5672+15672）
docker compose up -d

# 全套应用 profile（7 个应用 + 3 个中间件；默认 JRE8 基镜像）
docker compose --profile app up -d --build

# 只重新构建应用镜像（仓库根目录先打包 jar）
docker compose --profile app build
```

- 默认基镜像为 `eclipse-temurin:8-jre`（已实测通过，见 `docs/evidence/p1_docker_jre8_report.txt`）；如需在离线机器上使用已有其他 JRE 镜像，可在构建前设置 `APP_BASE_IMAGE`（例如 `$env:APP_BASE_IMAGE = 'eclipse-temurin:17-jre'`）。
- compose 中间件映射为 `13306/16379/5672/15672`，与本机 MySQL/Redis 不冲突；RabbitMQ `5672` 会与本机 RabbitMQ 冲突，启动 Docker 栈前先停本地 RabbitMQ。
- 实测记录：`docs/evidence/p1_docker_app_profile_report.txt`、`docs/evidence/p1_docker_e2e_report.txt`、`docs/evidence/p1_docker_jre8_report.txt`（默认 JRE8 基镜像复测：10 容器启动、网关开放端口/深链、E2E 2/2 通过）。

### 常用环境变量

| 类别 | 变量 |
|---|---|
| 网关 | `GATEWAY_PORT`（默认 8080）、`*_SERVICE_URI`、`LEGACY_URI`、`CAMPUS_GATEWAY_TOKEN`、`CAMPUS_DEV_RETURN_CODE`（dev 默认 true，生产设 false） |
| 公共/数据源 | `DB_HOST`、`DB_PORT`、`DB_PASSWORD`、`REDIS_HOST`、`REDIS_PORT`、`RABBITMQ_HOST/PORT/USER/PASSWORD`、`CAMPUS_INTERNAL_TOKEN` |
| order | `CAMPUS_MQ_ENABLED`、`CAMPUS_ORDER_TIMEOUT_SECONDS`（默认 900）、`CAMPUS_ORDER_TIMEOUT_SCAN_MS`、`CAMPUS_ORDER_RECONCILE_SECONDS`、`CAMPUS_ORDER_DELAY_TTL_MS`（默认 900000）、`CAMPUS_ORDER_SCHEDULER_ENABLED` |
| seckill | `CATALOG_SERVICE_URI`、`ORDER_SERVICE_URI`（默认 `http://127.0.0.1:8083`，待对账查询订单是否存在）、`CAMPUS_SECKILL_META_CACHE_SECONDS`（默认 45）、`CAMPUS_SECKILL_CONFIRM_TIMEOUT_MS`（默认 3000）、`CAMPUS_SECKILL_PENDING_TTL_SECONDS`（默认 1800）、`CAMPUS_SECKILL_PENDING_GRACE_SECONDS`（默认 60）、`CAMPUS_SECKILL_RECONCILE_SCAN_MS`（默认 5000）、`CAMPUS_SECKILL_TEST_ENDPOINT_ENABLED`（默认 false） |
| admin | `USER_SERVICE_URI`、`CATALOG_SERVICE_URI`、`ORDER_SERVICE_URI`、`CAMPUS_ADMIN_OVERVIEW_CACHE_SECONDS`（默认 10）、`CAMPUS_ADMIN_STATS_CONNECT_TIMEOUT_MS`（默认 400）、`CAMPUS_ADMIN_STATS_READ_TIMEOUT_MS`（默认 1200） |
| Nacos | starter 已接入但默认关闭（`NACOS_ENABLED=false` 静态 URI 路由）；开启后可将路由 URI 改为 `lb://campus-xxx-service` |

---

## 目录结构

```text
campus-bite/
├─ pom.xml                     父 POM：Spring Boot 2.3.12 / Spring Cloud Hoxton.SR12 / Java 8
├─ mvnw / mvnw.cmd / .mvn/     Maven Wrapper（Maven 3.9.9，无需系统预装 Maven）
├─ campus-common/              Result、UserHolder、TenantContext、鉴权/角色/内部 token 拦截器、RequestIdFilter、全局异常
├─ campus-gateway/             统一入口、全局过滤器链、路由、静态 portal 与 EdgeWebFilter
├─ campus-user-service/        账号/登录/签到/绑定商家/用户统计（campus_user）
├─ campus-catalog-service/     档口/菜品/分类/评价/库存预占释放/秒杀扣减（campus_catalog）
├─ campus-order-service/       普通订单 Saga/状态机/超时取消/对账/秒杀落单（campus_order）
├─ campus-seckill-service/     秒杀 Lua 预检/可靠投递/补偿（无业务库）
├─ campus-admin-service/       管理端 BFF 聚合/降级/缓存（无业务库）
├─ campus-legacy/              过渡单体（未迁出旧接口 + D1/D4 回归对象）
├─ campus-web/                 Vue 3 + TS 三端前端与 Playwright E2E
├─ portal/                     与网关 static/portal/ 同步的前端生产构建
├─ infra/                      docker-compose.yml、Dockerfile.app、mysql/init 初始化脚本
├─ benchmark/bench.py          经网关并发压测脚本
├─ scripts/                    一键启停 PowerShell 与 D1–D5 验收脚本
├─ .github/workflows/ci.yml    GitHub Actions：后端单测 + 前端构建
├─ docs/
│  ├─ 改造设计方案.md           架构拆分、DDL、接口与验收设计
│  ├─ interview_qa.md          面试问答、难点与边界说明
│  ├─ images/                   README 界面预览截图（真实页面截取）
│  ├─ evidence/                 各阶段验收、单测、压测、E2E、Docker 实测报告
│  └─ legacy/                   遗留模块说明与旧 portal 归档
├─ start-dev.bat / stop-dev.bat
└─ .gitignore / .dockerignore
```

---

## 已知边界与未完成项

### 未实现的可选/规划项

- **P5 可选**：`/admin/ops/**` 管理端敏感操作二次确认、`campus_admin` schema、操作审计表整体未实现（仅保留网关路由预留）。
- **D6 AI 只读收口**：`agent-service` Python AI V1 与 legacy 中的旧 AI 工具/审批接口仍保留；`start-dev.bat` 不启动 `agent-service`，新前端不调用；D6 计划删除旧写工具/审批并将其收口为只读导购（不阻塞当前交付）。
- **Nacos**：依赖已接入但默认关闭，未做注册发现与 `lb://` 路由在线实测。
- **工程化进阶**：已接入 GitHub Actions CI（Java 8 单测 + 前端类型检查/构建），未做 CD/自动部署、Kubernetes、HTTPS/域名、Prometheus/Grafana/SkyWalking/ELK 等生产级监控告警；无 ECharts 图表、秒杀倒计时/订单轮询、商家入驻、图片上传、D6 AI 导购页。
- **未做压测容量结论**：当前压测仅为小规模演示采样，不代表生产容量上限。

### 已知能力边界（面试时如实说明）

- 秒杀单取消不在当前 MVP（取消/超时取消/拒单只作用于普通单 `channel=1`）；
- 秒杀极端窗口（Redis 已扣但 DLQ 仍失败、补偿 Lua/待对账补偿失败、DB 库存为 0 进 DLQ 后 Redis/DB 漂移）不做强一致宣称，需要告警/人工核对；
- 未实现 `tb_order_outbox` 本地消息表；D3 对账未做“catalog 有 RESERVED 但订单不存在”的孤儿扫描；跨服务宕机注入由 Mock 单测覆盖，在线脚本未做真实停服注入；
- admin overview 缓存为单实例进程内缓存，多实例不共享；
- dev 验证码回显默认开启，生产必须关闭；E2E 为冒烟级而非全量回归。

---

## 历史模块与文档

- **`campus-legacy`**：仅保留尚未迁出的旧接口兼容，并作为 D1/D4 回归脚本的验证对象（D1 验证 role 403/401 与 `/voucher/list/1`；D4 验证旧秒杀入口已 404）。旧 AI 写工具 `POST /api/agent/tools/seckill` 仍存在但无监听器消费，**不应作为秒杀入口**。完整说明见 `docs/legacy/README.md`。
- **`agent-service/`**：历史 Python FastAPI + DeepSeek Function Calling V1，不属于演示主链路。`agent-service/.env` 含真实 API Key，已被 `.gitignore` 忽略，绝不入库、不打印。
- **`docs/改造设计方案.md`**：项目整体拆分、DDL、接口、验收口径与边界设计。
- **`docs/interview_qa.md`**：面向面试的项目介绍、核心链路问答、真实踩坑与能力边界。
- **`docs/evidence/`**：所有实测报告与日志。
- **`docs/images/`**：README 界面预览截图，可用 `cd campus-web && npm.cmd run screenshots` 重新生成。
- **`campus-web/README.md`**：前端目录、启动、E2E 与构建部署说明。

---

## 面试可讲要点

1. **渐进式拆分 + 统一网关**：先落网关安全/观测底座，再按 user → catalog → order → seckill → admin BFF 逐域迁移，网关路由可回退 legacy。
2. **秒杀最终一致链路**：Lua 原子预检 + 一人一单 → Publisher Confirm/Return 失败补偿 Lua → 消费者手工 ACK + 幂等表 + 条件更新防超卖 + DLQ；明确边界而非宣称强一致。
3. **订单 Saga + 对账**：预占/提交/释放、状态机、MQ 延迟队列超时取消、定时兜底、`status=0` 对账；普通下单与秒杀统一落 `tb_order`。
4. **租户隔离 fail-closed**：MyBatis-Plus 租户插件 + 网关身份头清洗注入 + 下游网关密钥校验，三层防线。
5. **BFF 聚合与降级**：并行聚合、超时控制、部分降级不伪造 0、不缓存降级结果、`refresh` 强制回源。
6. **全链可观测与可复现验收**：RequestId 网关透传 + MDC + 响应头；133 单测、D1–D5 脚本、E2E、压测与 Docker 实测证据齐全，GitHub Actions 自动跑单测与前端构建。
