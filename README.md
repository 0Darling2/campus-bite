# 校园食刻 · 分布式校园点餐平台（Phase D5 + 前端收口 P0 完成）

> 面向高校场景的点餐后端系统，以「Spring Cloud Gateway 统一入口 + 按业务域拆分微服务 + 高并发秒杀（Lua→MQ→order→catalog）+ Redis 缓存体系 + BFF 聚合看板与降级」为核心，
> 完整保留并展示 Java 后端工程能力：分布式事务 Saga/对账、租户隔离、幂等消费、故障补偿、全链 RequestId 观测、自动化验收与单测体系。

## 当前架构（Phase D5：admin-service BFF + 工程化收尾）

```
                浏览器（新前端/Portal）/ 脚本 / 压测（统一只访问网关）
                                  │
                                  ▼
                    campus-gateway :8080
      RequestId 透传 → CORS → Redis Token 鉴权 → 头清洗/身份注入 → 限流 → 路由
      ├─ 静态托管 /portal/ 新前端（Vue 3 生产构建：学生 H5 / 商家 / 管理员）
      │    + history 路由回退（/portal/** → /portal/index.html）
      └─ 静态 URI 路由（默认 NACOS_ENABLED=false；可切 Nacos lb://）
          │
          ├─ /user/**、/admin/merchants/**        → campus-user-service    :8081  (campus_user)
          ├─ /campus/**、/merchant/dishes/**、/admin/dishes/** → campus-catalog-service :8082 (campus_catalog)
          ├─ /campus/orders/**、/merchant/orders/**、/admin/orders/** → campus-order-service :8083 (campus_order)
          ├─ /voucher-order/seckill/**            → campus-seckill-service :8084  (无业务 DB，Redis + RabbitMQ)
          ├─ /admin/overview、/admin/ops/**       → campus-admin-service   :8085  (BFF，无业务 DB)
          └─ 尚未迁出的旧接口                        → campus-legacy          :8090  (过渡单体，D6 收口)

  服务间内部调用：/internal/** 必须携带 X-Internal-Token，直连服务；经网关访问 /internal/** 一律 404
  中间件：MySQL 8（分 schema）、Redis、RabbitMQ（D3 延迟队列 / D4 秒杀链路）
```

## 工程结构

```
campus-bite/                  父 POM（Spring Boot 2.3.12 + Spring Cloud Hoxton.SR12 + SCA 2.2.6 BOM，Java 8）
├─ campus-common/             公共契约：Result、UserDTO/UserHolder、TenantContext、@RequireRole、
│                             GatewayIdentityInterceptor / RoleAuthInterceptor / InternalTokenInterceptor、
│                             RequestIdFilter（D5：MDC requestId + 响应头回写 + finally 清理）、GlobalExceptionAdvice
├─ campus-gateway/            统一入口 :8080（RequestId/CORS/Token 鉴权/身份注入/限流/路由 + 静态托管新前端 /portal/ 与 SPA history 回退）
├─ campus-user-service/       :8081 账号/登录/签到/管理员绑定商家（schema campus_user）；D5 新增 GET /internal/user/stats
├─ campus-catalog-service/    :8082 档口/菜品/套餐/评价/分类、tb_dish 租户插件、菜品详情缓存、
│                             tb_stock_reservation 库存预占/释放、D4 秒杀扣减 tb_seckill_deduction；
│                             D5 新增 GET /internal/catalog/stats（CatalogStatsService）
├─ campus-order-service/      :8083 普通订单 Saga、商家订单状态机、管理员订单审计、超时取消（调度兜底 / RabbitMQ 延迟队列）、
│                             status=0 对账、D4 秒杀落单消费者 order.seckill.create；
│                             D5 新增 GET /internal/order/stats（OrderMapper.sumCompletedAmount）
├─ campus-seckill-service/    :8084 秒杀服务：POST /voucher-order/seckill/{id}，元数据短缓存 + seckill.lua 原子预检
│                             → RabbitMQ Publisher Confirm/Return → 失败补偿 Lua；不写订单库
├─ campus-admin-service/      :8085 D5 新增：管理端 BFF，无 DataSource/无业务表；
│                             GET /admin/overview 并行聚合 user/catalog/order 三域统计（超时/失败部分降级、短 TTL 缓存）
├─ campus-legacy/             过渡单体 :8090（仅保留未迁旧接口；旧单体秒杀控制器/监听器已下线）
├─ infra/                     docker-compose.yml（MySQL/Redis/RabbitMQ，Nacos 可选 profile）
│                             + Dockerfile.app + app profile 全套 7 个服务（已用本地 JRE17 基镜像实测，见下方说明）
├─ .dockerignore              Docker 构建上下文裁剪（app profile 仅保留各模块可执行 jar）
├─ benchmark/bench.py         压测脚本（D5 起默认经网关 :8080/--base 指定）
├─ campus-web/                三端前端（已替换网关旧 portal）：Vue 3 + TS + Vite + Pinia + Vue Router，
│                             学生 H5 用 Vant 4、商家/管理员后台用 Element Plus；含 Playwright 真实浏览器 E2E 冒烟；
│                             生产构建 base=/portal/，产物部署到网关 static/portal/（详见 campus-web/README.md）
├─ start-dev.bat / stop-dev.bat 一键启动/停止包装脚本（调用 scripts/start-dev.ps1 与 scripts/stop-dev.ps1）
├─ scripts/start-dev.ps1      一键启动 RabbitMQ + 7 个后端 + Vite 前端（UTF-8 BOM，适配 Windows PowerShell 5.1）
├─ scripts/stop-dev.ps1       按 logs/pids.json 停止脚本启动的服务
├─ scripts/verify_d1.py       Phase D1 验收脚本（T1–T11 / G1–G6）
├─ scripts/verify_d2.py       Phase D2 验收脚本（路由/租户隔离/菜品缓存/内部调用/下游纵深）
├─ scripts/verify_d3.py       Phase D3 验收脚本（订单 Saga/状态机/超时/对账，--mq 真实 broker）
├─ scripts/verify_d4.py       Phase D4 验收脚本（秒杀 S1–S6 / G10–G11 / 故障注入补偿 / 死信重试 / 旧秒杀下线）
├─ scripts/verify_d5.py       Phase D5 验收脚本（full：新前端 portal/三角色/内部统计/overview 聚合与缓存/RequestId/安全；
│                             degraded：下游宕机部分降级且不缓存降级结果）
├─ portal/                    仓库根同步的 portal 副本（与网关 static/portal/ 的构建产物完全一致）
├─ docs/legacy/               遗留模块说明（README.md）与旧 D5 静态三标签 portal 归档（portal_d5_legacy.html，不对外托管）
└─ docs/evidence/             d1_* ~ d5_* 验收报告、P0 E2E 报告、压测报告、单测日志与回归报告
```

## 一键启动/停止（推荐）

前提：本机 MySQL(3306)、Redis(6379) 已运行；便携版 RabbitMQ 位于 `F:\develop\RabbitMQ`；环境变量 `DB_PASSWORD` 可提前设置（未设置时脚本会用安全输入提示一次，不写入文件、不打印明文）。

```powershell
# 在项目根目录 F:\develop\校园食刻\campus-bite 下执行（或直接双击 start-dev.bat）
.\start-dev.bat
# 等价于：powershell -NoProfile -File .\scripts\start-dev.ps1

# 停止脚本启动的全部服务（只按 logs\pids.json 记录停止，不碰 8080 等无关进程）
.\stop-dev.bat
```

脚本会依次完成：
1. 检查 JDK 8（默认 `C:\Program Files\Java\jdk1.8.0_181`，也可用 `-JavaHome` 指定；即使 `JAVA_HOME` 指向高版本也会优先选 JDK 8）、MySQL、Redis 与端口占用；8080 被占用时网关自动改用 18080。
2. jar 缺失时自动执行 `mvn.cmd -o -DskipTests package`；`campus-web/node_modules` 缺失时自动 `npm.cmd install`。
3. 后台启动 RabbitMQ → catalog/order（带 `CAMPUS_MQ_ENABLED=true`）→ user/seckill/admin/legacy/gateway → 新前端 Vite，等待端口全部就绪后输出访问地址。
4. 日志写到 `logs/<服务名>.log` 与 `.err.log`，PID 记录在 `logs/pids.json`（`logs/` 已加入 `.gitignore`）。

可选参数：`-SkipRabbit`、`-SkipFrontend`、`-GatewayPort 18080`、`-JavaHome "D:\jdk8"`。

启动后：
- 统一门户（新前端三端，网关托管生产构建）：http://127.0.0.1:18080/portal/index.html （网关为 8080 时用 8080）
- 开发前端（Vite HMR）：http://127.0.0.1:5173/login
- RabbitMQ 管理界面：http://127.0.0.1:15672 （guest/guest）

## 手动启动（本机开发，JDK 8）

```bash
# 1) 初始化数据库（首次，按顺序执行；campus_db 旧库仍需存在给 legacy 用）
mysql -u root -p --default-character-set=utf8mb4 < infra/mysql/init/00_init_databases.sql
mysql -u root -p --default-character-set=utf8mb4 < infra/mysql/init/10_campus_user.sql
mysql -u root -p --default-character-set=utf8mb4 < infra/mysql/init/20_campus_catalog.sql
mysql -u root -p --default-character-set=utf8mb4 < infra/mysql/init/25_campus_catalog_stock_reservation.sql
mysql -u root -p --default-character-set=utf8mb4 < infra/mysql/init/26_campus_catalog_seckill_deduction.sql
mysql -u root -p --default-character-set=utf8mb4 < infra/mysql/init/30_campus_order.sql

# 2) 构建并运行单测（离线）
mvn -o test
mvn -o -DskipTests package

# 3) 按需启动服务（都默认监听 127.0.0.1；JDK 8 无需 --add-opens）
#    D5 看板/portal/三角色冒烟至少需要：user :8081、catalog :8082、order :8083、admin :8085、gateway :8080（或 18080）
java -jar campus-user-service/target/campus-user-service-0.0.1-SNAPSHOT.jar         # :8081
java -jar campus-catalog-service/target/campus-catalog-service-0.0.1-SNAPSHOT.jar   # :8082
java -jar campus-order-service/target/campus-order-service-0.0.1-SNAPSHOT.jar       # :8083
java -jar campus-seckill-service/target/campus-seckill-service-0.0.1-SNAPSHOT.jar   # :8084
java -jar campus-admin-service/target/campus-admin-service-0.0.1-SNAPSHOT.jar       # :8085
java -jar campus-legacy/target/campus-legacy-0.0.1-SNAPSHOT.jar                     # :8090（D1/D4 回归需要）
java -jar campus-gateway/target/campus-gateway-0.0.1-SNAPSHOT.jar                   # :8080
# 若 8080 被其他程序占用：GATEWAY_PORT=18080 java -jar campus-gateway/target/campus-gateway-0.0.1-SNAPSHOT.jar

# 可选：D3/D4 验收用的短阈值 + RabbitMQ 配置
#   catalog：CAMPUS_MQ_ENABLED=true java -jar campus-catalog-service/...
#   order：  CAMPUS_MQ_ENABLED=true CAMPUS_ORDER_TIMEOUT_SECONDS=8 CAMPUS_ORDER_TIMEOUT_SCAN_MS=500 \
#            CAMPUS_ORDER_RECONCILE_SECONDS=2 CAMPUS_ORDER_RECONCILE_SCAN_MS=1000 \
#            CAMPUS_ORDER_DELAY_TTL_MS=8000 CAMPUS_ORDER_SCHEDULER_ENABLED=false \
#            java -jar campus-order-service/...
#   seckill：CAMPUS_SECKILL_TEST_ENDPOINT_ENABLED=true java -jar campus-seckill-service/...（仅验收时打开，生产默认 false）
```

- 前端/脚本统一只访问网关：`http://127.0.0.1:8080/portal/index.html`（`/`、`/portal/` 会 302 到该地址）；新前端使用相对同源路径，不直连任何下游端口；`/portal/**` 的前端 history 深链（如 `/portal/student/stalls`）由网关 `EdgeWebFilter` 内部转发到 `/portal/index.html`，刷新不 404。
- Docker：`cd infra && docker compose up -d` 启动中间件（默认映射 `13306/16379/5672/15672`，与宿主 MySQL/Redis 不冲突，但 RabbitMQ 5672 会与本机便携版冲突，需先停本地服务）；`mvn -o -DskipTests package` 后执行 `GATEWAY_PORT=18080 docker compose --profile app up -d --build` 可拉起全套 7 个应用服务 + 3 个中间件（`infra/Dockerfile.app`，根 `.dockerignore` 裁剪上下文）。
  - **实测结果（2026-12-18）**：本机 Docker Desktop 网络无法访问 Docker Hub 拉取默认 `eclipse-temurin:8-jre`，因此通过 `APP_BASE_IMAGE=eclipse-temurin:17-jre` 使用本机已有 JRE17 基镜像完成 7 个应用镜像构建与全部 10 个容器启动；经网关跑通新 portal/深链/验证码登录、legacy `/voucher/list/1` 200 与**浏览器 E2E 2/2**。默认 `BASE_IMAGE` 仍保持 `eclipse-temurin:8-jre`，网络可达时可直接用默认值，但该默认镜像未在本机实际拉取运行。
  - 实测中修复：legacy 启动预热容错（旧库表缺失不阻塞启动）、legacy `RedissonConfig` 改读 `spring.redis.host/port`（`REDIS_HOST/REDIS_PORT` 容器可用）、compose legacy 使用 `campus_catalog` 种子表兼容全新初始化数据库。
  - 证据：`docs/evidence/p1_docker_app_profile_report.txt`、`docs/evidence/p1_docker_e2e_report.txt`。
- 可配置环境变量（均有本地默认值）：
  - 网关：`GATEWAY_PORT`、`USER_SERVICE_URI`、`CATALOG_SERVICE_URI`、`ORDER_SERVICE_URI`、`SECKILL_SERVICE_URI`、`ADMIN_SERVICE_URI`（默认 `http://127.0.0.1:8085`）、`LEGACY_URI`、`AGENT_SERVICE_URI`、`CAMPUS_GATEWAY_TOKEN`、`CAMPUS_DEV_RETURN_CODE`（dev 验证码回显，默认 true，生产须设 false）；
  - 下游服务：`USER_SERVICE_PORT`、`CATALOG_SERVICE_PORT`、`ORDER_SERVICE_PORT`、`SECKILL_SERVICE_PORT`、`ADMIN_SERVICE_PORT`、`SERVER_ADDRESS`、`CAMPUS_GATEWAY_TOKEN`（与网关一致）、`CAMPUS_INTERNAL_TOKEN`（`/internal/**` 共享密钥）、`DB_HOST/DB_PORT/DB_PASSWORD`、`REDIS_HOST/REDIS_PORT`、`CAMPUS_DISH_CACHE_ENABLED`；
  - admin-service（D5）：`USER_SERVICE_URI`、`CATALOG_SERVICE_URI`、`ORDER_SERVICE_URI`（三域统计回源地址）、`CAMPUS_ADMIN_OVERVIEW_CACHE_SECONDS`（看板短缓存 TTL，默认 10 秒）、`CAMPUS_ADMIN_STATS_CONNECT_TIMEOUT_MS`（下游连接超时，默认 400ms）、`CAMPUS_ADMIN_STATS_READ_TIMEOUT_MS`（下游读取超时，默认 1200ms）；
  - seckill-service（D4）：`CATALOG_SERVICE_URI`、`CAMPUS_SECKILL_META_CACHE_SECONDS`（活动元数据缓存秒数，默认 45）、`CAMPUS_SECKILL_CONFIRM_TIMEOUT_MS`（等待 Confirm 超时毫秒，默认 3000）、`CAMPUS_SECKILL_COMPENSATE_MARKER_TTL_SECONDS`（补偿幂等标记 TTL，默认 7 天）、`CAMPUS_SECKILL_TEST_ENDPOINT_ENABLED`（故障注入端点开关，默认 false）；
  - catalog-service（D4）：`CAMPUS_MQ_ENABLED=true` 时监听 `catalog.seckill.deduct` 与 `catalog.stock.release`；内部接口 `GET /internal/catalog/seckill-vouchers`、`GET /internal/catalog/seckill-vouchers/{id}`、`POST /internal/catalog/seckill/deduct`、`GET /internal/catalog/stats`（均需 `X-Internal-Token`）；
  - order-service 订单参数：`CAMPUS_ORDER_TIMEOUT_SECONDS`（默认 900）、`CAMPUS_ORDER_TIMEOUT_SCAN_MS`（默认 5000）、`CAMPUS_ORDER_RECONCILE_SECONDS`（默认 60）、`CAMPUS_ORDER_RECONCILE_SCAN_MS`（默认 5000）、`CAMPUS_ORDER_SCHEDULER_ENABLED`（默认 true）、`CAMPUS_MQ_ENABLED`（默认 false）、`CAMPUS_ORDER_DELAY_TTL_MS`（默认 900000）；
  - RabbitMQ（`CAMPUS_MQ_ENABLED=true` 或 seckill-service 使用）：`RABBITMQ_HOST`（默认 127.0.0.1）、`RABBITMQ_PORT`（默认 5672）、`RABBITMQ_USER`/`RABBITMQ_PASSWORD`（默认 guest/guest）；
  - Nacos：starter 已接入但默认关闭（`NACOS_ENABLED=false`，静态 URI 路由）；开启后按需把路由 URI 改为 `lb://campus-xxx-service`。

## 自动化验收（全部经网关）

```bash
# D5 主验收（需 user/catalog/order/admin/gateway/seckill 运行；不写任何业务表，仅清理 rate:gw:* 与自建 login:token:*）
python scripts/verify_d5.py --gateway http://127.0.0.1:18080 --report docs/evidence/d5_verify_report.txt
# D5 降级验收：先停掉某个下游（示例停 catalog），再执行；验证通过后重启 catalog 即可恢复完整数据
python scripts/verify_d5.py --mode degraded --degraded-domain catalog --gateway http://127.0.0.1:18080 \
  --report docs/evidence/d5_verify_degrade_report.txt

# D4（需 RabbitMQ + catalog/order CAMPUS_MQ_ENABLED=true + seckill 测试端点开启 + legacy 启动）
python scripts/verify_d4.py --gateway http://127.0.0.1:18080 --report docs/evidence/d4_verify_report.txt
# D3（MQ 实测加 --mq）
python scripts/verify_d3.py --gateway http://127.0.0.1:18080 --mq --report docs/evidence/d3_verify_report_mq.txt
# D2 / D1 回归
python scripts/verify_d2.py --gateway http://127.0.0.1:18080 --report docs/evidence/d2_verify_report.txt
python scripts/verify_d1.py --gateway http://127.0.0.1:18080 --legacy http://127.0.0.1:8090 --report docs/evidence/d1_verify_report.txt

# D5 经网关压测（先经网关登录取学生 token）
python benchmark/bench.py --base http://127.0.0.1:18080 --concurrency 10 --requests 100 --token <学生token>

# P0 真实浏览器 E2E 冒烟（需整套服务已启动；Playwright 复用本机 Edge，不下载浏览器）
cd campus-web
npm.cmd run e2e
# 可选：E2E_BASE_URL=http://127.0.0.1:8080；首次运行需 npm.cmd install
```

### D5 实测证据（docs/evidence/）

| 项 | 结果 | 证据文件 |
|---|---|---|
| D5 主验收（新前端 portal 静态托管/三角色冒烟/商家 A/B 租户隔离/内部 stats/overview 聚合与缓存/RequestId 全链/安全） | **8 PASS / 0 FAIL / 0 SKIP** | `d5_verify_report.txt` |
| D5 下游宕机部分降级（停 catalog：degraded=true、unavailable=[catalog]、user/order 数据保留、不缓存降级结果；重启后恢复） | **2 PASS / 0 FAIL / 0 SKIP** | `d5_verify_degrade_report.txt` |
| 全量单测 `mvn -o test` | **108 用例，0 失败，3 跳过**（common 12 + gateway 11 + user 8 + catalog 24 + order 20 + seckill 9 + admin 4 + legacy 20，其中 legacy 3 个旧手动脚本 `@Disabled`） | `d5_mvn_test.log` |
| D1 回归 | **36 PASS / 0 FAIL / 2 SKIP** | `d5_d1_regression_report.txt` |
| D2 回归 | **38 PASS / 0 FAIL / 3 SKIP** | `d5_d2_regression_report.txt` |
| D3 MQ 回归 | **27 PASS / 0 FAIL / 2 SKIP** | `d5_d3_regression_report.txt` |
| D4 回归 | **19 PASS / 0 FAIL / 0 SKIP** | `d5_d4_regression_report.txt` |
| 经网关压测（并发 10 × 100 请求，3 场景） | 档口详情缓存命中 294.7 QPS / P95 46.6ms；档口列表 DB 分页 245.7 QPS / P95 54.2ms；秒杀只读预览 318.2 QPS / P95 40.8ms；**全部 0 错误** | `d5_benchmark_report.txt` |
| P0 真实浏览器 E2E 冒烟（Playwright + 本机 Edge，访问网关托管的新 portal：深链刷新、学生下单/秒杀预览、商家接单完成、管理员看板/审计，并断言无 JS 错误/失败请求） | **2 PASS / 0 FAIL** | `p0_e2e_smoke_report.txt` |
| P1 Docker app profile 实测（10 容器启动、网关 portal/深链/登录、legacy 读接口、浏览器 E2E 2/2；本机网络限制下使用本地 `eclipse-temurin:17-jre` 作 `APP_BASE_IMAGE`，默认仍为 JRE8） | **通过（JRE17 基镜像）** | `p1_docker_app_profile_report.txt`、`p1_docker_e2e_report.txt` |

> 压测为短时小规模演示采样，受本机资源与其他进程影响，仅用于证明经网关执行链路可用，不代表容量上限。

## D5 实现要点

### 1. campus-admin-service（管理端 BFF）
- 无 DataSource、无 MyBatis/Redis，只依赖 `campus-common` + Web；`@RequireRole(2)` 仅管理员可访问 `/admin/overview`（网关预检 + 下游纵深）。
- 并行聚合三域内部统计接口（`RestTemplate` + 固定 3 线程池，单下游 connect 400ms / read 1200ms，整体聚合超时 2500ms）：
  - user：`students / merchants / admins / totalUsers`
  - catalog：`stalls / dishes / onSaleDishes / vouchers / seckillVouchers`
  - order：`orders / normalOrders / seckillOrders / creating / waitingAccept / preparing / completed / cancelled / completedAmount`
- **部分降级不伪造 0**：任一域超时/异常时返回 `degraded=true`、`unavailable=[域...]`、`errors={域: 摘要}`，其余域字段照常返回，缺失域字段不出现；降级结果**不写入缓存**，下游恢复后下一次请求可立即完整返回。
- **短 TTL 缓存**：`cacheSeconds`（默认 10s）内成功结果命中返回 `cache=HIT`；`?refresh=true` 绕过缓存强制回源并返回 `cache=MISS`；`generatedAt` 为聚合生成时间。
- `/admin/ops/**` 仅网关路由预留，P5 可选二次确认审批整体未实现（设计允许回滚/可选）。

### 2. 全链 RequestId + MDC 观测
- 网关 `RequestIdFilter`（最高优先级）：合法 `X-Request-Id`（`[A-Za-z0-9_-]{8,64}`）透传，否则生成 UUID；写入请求头与响应头，并输出带 requestId 的访问日志（method/path/status）。
- `campus-common` 新增 `RequestIdFilter`（`@Component`，`OncePerRequestFilter`，`@Order(HIGHEST_PRECEDENCE)`）：读取/校验请求头，写入 SLF4J MDC `requestId`，回写响应头，`finally` 清理 MDC；各服务 `logging.pattern.console` 统一带 `%X{requestId:-}`。
- `RequestIdFilterTest`（3 用例）覆盖合法透传、非法生成 UUID、异常时清理 MDC。

### 3. 三角色同源新前端（campus-web，P0 已替换旧 portal）
- `campus-web/`（Vue 3 + TS + Vite + Pinia + Vue Router；学生 H5 Vant 4、商家/管理员 Element Plus）以 `VITE_BASE_PATH=/portal/` 生产构建，产物部署在网关 `static/portal/`，网关 `/portal/index.html` 同源托管；仓库根 `portal/` 保持同步；旧静态三标签 portal 归档到 `docs/legacy/portal_d5_legacy.html`。
- 网关 `EdgeWebFilter` 对 `/portal/**` 无扩展名的前端 history 路由（如 `/portal/student/stalls`）内部转发到 `/portal/index.html`，带扩展名的静态资源保持原路径。
- 前端代码不直连任何下游端口，也不含旧 AI 审批/写工具入口；统一验证码登录后按角色进入三端：
  - **学生 H5**：档口分类/搜索、菜品弹层购物车 + 备注 + 幂等键下单、秒杀资格预览/抢购、我的订单/取消（秒杀单不可取消）；
  - **商家工作台**：菜品分页/新增/编辑/上下架/删除、订单分页/状态筛选/接单/拒单/完成（租户隔离由后端强制）；
  - **管理员后台**：BFF 看板（按域分组、degraded/cache/generatedAt 展示、缺失字段显示 `—` 不伪造 0、刷新/强制刷新）、商家绑定/解绑、菜品/订单只读审计。
- 真实浏览器 E2E：`campus-web` 使用 Playwright + 本机 Edge（`channel: 'msedge'`，不下载浏览器），直接访问网关托管的 `/portal/` 生产构建，冒烟三端核心闭环与深链刷新，失败自动截图/trace。

### 4. 工程化与验证
- `campus-common` 已有统一 `Result` 包络、`GlobalExceptionAdvice` 统一异常；D5 保持 `Result` 字段兼容前端/脚本，请求追踪通过响应头 `X-Request-Id` + MDC 日志关联。
- `scripts/verify_d5.py` 仅标准库 + `mysql` 只读计数；不写业务表、不 FLUSH Redis，仅清理 `rate:gw:*` 与脚本自建 `login:token:*`。

## D4 秒杀链路（保留，回归通过）

`POST /voucher-order/seckill/{id}`（网关 5 次/秒/用户限流，需学生角色）→ 元数据校验/时间窗（Redis `seckill:meta:{id}` 45s 缓存，回源 catalog）→ RedisIdWorker 生成 orderId → `seckill.lua` 原子预检（sismember 先于库存检查；成功返回 0 / 库存不足 1 / 重复 2 / 库存 key 缺失 -1 懒预热）→ 发 `campus.order` routingKey `seckill.order.create`（JSON，Publisher Confirm + mandatory Return，超时 3s）→ 投递失败执行 `seckill_compensate.lua` 补偿并返回“系统繁忙，请稍后重试”；成功同步返回 orderId。
- order-service `SeckillOrderListener` 消费 `order.seckill.create`（手工 ACK）幂等落 `tb_order(channel=2,status=10)` + `tb_order_item(voucher_id)` 后发 `catalog.seckill.deduct`（异常降级直连 catalog）；失败进 `order.seckill.create.dlq`（重试落单）。
- catalog-service `SeckillDeductListener` 消费 `catalog.seckill.deduct`（手工 ACK）：事务内 `tb_seckill_deduction(order_id PK)` 幂等 + 条件 `UPDATE tb_seckill_voucher SET stock=stock-1 WHERE voucher_id=? AND stock>0`，DB 库存为 0 则回滚并 nack 进 `catalog.seckill.deduct.dlq`。
- 旧单体 `VoucherOrderController`、`SeckillVoucherListener` 已删除，legacy `seckill.lua` 已移除旧 Stream 写入；`tb_voucher_order` 停写，“我的订单”统一读 `tb_order`。
- 已知边界：秒杀单取消不在本期 MVP（学生取消/超时取消只作用于 `channel=1` 普通单，reject 也限定普通单）；极端一致性窗口（Redis 已扣但 DLQ 仍失败、补偿 Lua 执行失败、DB 库存为 0 进 DLQ 后 Redis/DB 漂移）不宣称强一致，需告警/人工核对；故障注入端点默认关闭且必须 `X-Internal-Token` 直连，经网关 `/internal/**` 404；seckill-service 启动时 catalog 未就绪会 WARN 并由首次请求懒预热兜底。

## D3/D2/D1 能力与已知边界

- **D3 订单**：下单 Saga（预占库存→落单→失败释放）、状态机（只允许合法流转）、学生取消/商家拒单/超时取消后回补库存、`status=0` 临时单对账；`CAMPUS_MQ_ENABLED=true` 时通过 RabbitMQ 延迟队列 `order.delay.queue`（TTL+DLX）触发超时取消、`order.cancelled` 事件经 `catalog.stock.release` 回补库存；默认 false 由 `OrderMaintenanceScheduler` 定时扫描兜底。对账任务目前只处理“订单 status=0 与 catalog 预占不一致”两种悬挂，未做“catalog 有 RESERVED 但订单不存在”的孤儿扫描；跨服务宕机注入由 `OrderServiceTest` Mock 单测覆盖，在线脚本未停服做真实宕机注入；D3 验收测试订单保留作审计记录（remark 以 `verify_d3` 开头）。
- **D2 用户/目录**：`campus_user`/`campus_catalog` 独立 schema；`tb_dish` 等租户表 fail-closed 租户插件（商家 A/B 仅见各自档口）；菜品详情逻辑过期缓存 + 空值防穿透；内部接口 `X-Internal-Token` 保护。Nacos 默认关闭，未实测注册发现 `lb://`。
- **D1 网关安全底座**：Token 鉴权、CORS、角色预检、限流（验证码/登录/秒杀/下单）、身份头清洗注入、统一异常包络；dev 验证码回显默认开启，生产必须关闭。
- **legacy 过渡单体（非主链路）**：`campus-legacy` 仅保留尚未迁出的旧接口兼容，并作为 D1/D4 回归脚本的验证对象（D1 验证 role 403/401 与 `/voucher/list/1`；D4 验证旧秒杀入口已 404）；旧 AI 写工具 `POST /api/agent/tools/seckill` 仍存在但无监听器消费，不应作为秒杀入口。新前端三端不调用 legacy，计划在 D6（可选，AI 只读收口）统一删除。遗留模块完整定位见 `docs/legacy/README.md`。
- **D5 未做/未验证项（如实说明）**：P5 可选的 `/admin/ops/**` 二次确认与 `campus_admin` schema 整体未实现；admin overview 为单实例进程内短缓存（多实例不共享，最终一致非实时）；Docker app profile 已用本地 `eclipse-temurin:17-jre` 基镜像实测通过（默认 `eclipse-temurin:8-jre` 基镜像因本机网络拉取失败未实际验证）；`agent-service`（Python AI V1）仍在仓库中，新前端已不展示其入口，是否改造为经网关只读导购属 D6 可选；本机测试使用 18080 端口（8080 被无关进程占用），文档默认端口仍为 8080，均经 `GATEWAY_PORT`/`--gateway` 参数支持。
- **前端收口（P0 已完成）**：`campus-web/` 已替换网关旧 portal 并新增 Playwright + Edge 真实浏览器 E2E 冒烟（2 用例通过，覆盖深链刷新、学生下单/秒杀预览、商家接单完成、管理员看板/审计及浏览器错误断言）。仍属核心三端 MVP：暂无 ECharts 图表、秒杀倒计时/订单轮询、商家入驻/图片上传、D6 AI 导购页；E2E 为冒烟级（非全量回归），测试订单 remark 以 `e2e-smoke-` 开头保留审计。启动与 E2E 说明见 `campus-web/README.md`。

## 面试可讲亮点

1. **Strangler 渐进拆分 + 统一网关**：D1 先把鉴权/限流/观测/安全底座落网关，再按 user→catalog→order→seckill→admin BFF 逐域迁移，网关路由可回滚到 legacy，过渡期风险可控。
2. **秒杀最终一致链路**：Lua 原子预检 + 一人一单、Publisher Confirm/Return 失败补偿 Lua、消费者手工 ACK + 主键幂等表 + 条件更新防超卖、DLQ 重试，明确列出不一致窗口而非宣称强一致。
3. **租户隔离 fail-closed**：MyBatis-Plus 租户插件在 `TenantContext=NONE` 时拒绝访问租户表，商家只能看到自己档口数据，网关身份头由网关清洗注入、下游校验网关密钥。
4. **Saga + 对账**：下单预占/提交/释放、超时取消（调度兜底/MQ 延迟队列）、status=0 对账补全或取消，失败场景通过 Mock 单测与 MQ 真实链路共同覆盖。
5. **BFF 聚合与降级**：短 TTL 缓存、`refresh` 强制回源、下游超时/宕机部分降级且不缓存降级结果，不伪造 0，前端明确展示 degraded/unavailable。
6. **全链可观测与自动化验收**：RequestId 网关透传 + 公共 Filter MDC + 响应头回写；D1–D5 脚本 + 108 单测 + 经网关压测全部落证据文件。

## AI 导购 V1（历史背景，非 D5 主线）

仓库仍保留 `agent-service/`（Python FastAPI + DeepSeek Function Calling）与 `campus-legacy` 中旧 AI 工具/审批接口作为历史 V1：
- **不属于演示主链路**：`start-dev.bat` 不启动 `agent-service`，新前端三端也不调用它；`campus-legacy` 仅作过渡兼容与 D1/D4 回归对象。完整说明见 `docs/legacy/README.md`。
- 旧链路为 agent-service :8000 → 旧审批闸门/写工具；新前端门户已不再直连或展示旧 AI 审批/写工具。
- `agent-service/.env` 含真实 API Key，已被 `.gitignore` 忽略，绝不入库、不打印；本机无该文件时 agent-service 相关流程不可用。
- 下一步可选 Phase D6：AI 只读收口（agent-service 经网关 `/api/agent/**`、删除旧写工具与审批接口、SYSTEM_PROMPT 改只读导购），不阻塞 D1–D5 交付。
