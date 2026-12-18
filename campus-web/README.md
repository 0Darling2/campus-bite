# campus-web · 校园食刻前端（已替换网关 portal）

> Vue 3 + TypeScript + Vite 单仓三端前端：学生 H5（Vant 4）、商家工作台与管理员后台（Element Plus）。
> 生产构建（`VITE_BASE_PATH=/portal/`）已部署到网关 `campus-gateway/src/main/resources/static/portal/` 并替换旧三标签 portal；旧 portal 归档于 `docs/legacy/portal_d5_legacy.html`。

## 选型（已与需求确认）

| 维度 | 方案 |
|---|---|
| 框架 | Vue 3（`<script setup>`）+ TypeScript |
| 构建 | Vite 6 |
| 路由 | Vue Router 4（history 模式，角色路由守卫） |
| 状态 | Pinia（登录态/token 仓库） |
| UI | 学生端 Vant 4；商家/管理员后台 Element Plus 2 |
| HTTP | Axios 统一封装 + `json-bigint` 无损解析雪花订单号 |
| 形态 | 学生 H5 移动布局 + 商家/管理员 PC 后台同仓 |
| 范围 | 核心三端闭环 MVP + Playwright 真实浏览器 E2E 冒烟（不含图表，后续可迭代） |

## 目录结构

```
campus-web/
├─ vite.config.ts          dev proxy（/user /campus /merchant /admin /voucher-order /api/agent → 网关）
├─ .env.development        VITE_GATEWAY_TARGET / VITE_BASE_PATH=/
├─ .env.production         VITE_BASE_PATH=/portal/（网关同源托管的生产构建）
├─ playwright.config.ts    真实浏览器 E2E 配置（默认 channel=msedge，直接访问网关 portal）
├─ e2e/smoke.spec.ts       P0 浏览器冒烟：深链刷新 + 三端核心闭环 + 无 JS/网络错误断言
└─ src/
   ├─ api/
   │  ├─ http.ts           Axios 实例：自动带 authorization、X-Request-Id、Result 解包、ApiError
   │  ├─ index.ts          authApi / campusApi / merchantApi / adminApi
   │  └─ types.ts          与后端 VO/实体对齐的 TypeScript 类型
   ├─ stores/auth.ts       登录态、角色、/user/me、登出
   ├─ router/index.ts      登录页 + /student/** + /merchant/** + /admin/** 路由守卫
   ├─ layouts/
   │  ├─ MobileLayout.vue  学生 H5 底部导航（点餐/秒杀/订单）
   │  └─ DesktopLayout.vue 商家/管理员侧边栏工作台
   ├─ utils/format.ts      分→元、订单状态、时间、幂等键
   └─ views/
      ├─ LoginView.vue     统一验证码登录（演示账号快速填入、dev 验证码回填）
      ├─ student/          StallsView（档口/菜品/购物车下单）、SeckillView（秒杀预览+抢购）、OrdersView（我的订单/取消）
      ├─ merchant/         MerchantDishesView（菜品 CRUD/上下架）、MerchantOrdersView（接单/拒单/完成）
      └─ admin/            AdminOverviewView（看板/降级提示/强制刷新）、AdminMerchantsView（绑定/解绑）、
                           AdminDishesView（只读审计）、AdminOrdersView（只读审计）
```

## 启动

```bash
# 1) 根目录先执行 start-dev.bat（或按根 README 启动后端与网关）
# 2) 开发模式（Vite HMR，默认代理到 http://127.0.0.1:8080，可覆盖）
cd campus-web
npm install
VITE_GATEWAY_TARGET=http://127.0.0.1:18080 npm run dev
# 浏览器打开 http://127.0.0.1:5173/login

# 3) 生产构建并部署到网关 portal（修改前端后同步产物）
cd campus-web
npm run build
# 将 dist/ 内容复制到 ../campus-gateway/src/main/resources/static/portal/ 与 ../portal/ 后重新打包 gateway

# 4) 真实浏览器 E2E 冒烟（需整套服务已启动；默认访问网关 http://127.0.0.1:18080）
npm run e2e
# 可选：E2E_BASE_URL=http://127.0.0.1:8080 npm run e2e；需要本机已安装 Edge（或 E2E_CHANNEL=chrome）
# HTML 报告输出到 playwright-report/（已忽略），失败时 test-results/ 保留截图与 trace
```

- 生产构建：`.env.production` 默认 `VITE_BASE_PATH=/portal/`，`npm run build` 先 `vue-tsc --noEmit` 再 `vite build`，产物在 `dist/`；网关依托静态资源 `/portal/**` 与 `EdgeWebFilter` history 路由回退托管。
- 开发模式：`VITE_GATEWAY_TARGET` 默认 `http://127.0.0.1:8080`，可在 `.env.development` 或命令行覆盖；前端源码不直连任何下游端口，dev proxy 会把 Origin 改写为网关地址以通过网关 CORS 白名单。
- 生产/门户入口：`http://127.0.0.1:18080/portal/index.html`（网关为 8080 时用 8080），`/`、`/portal/` 302 到该入口。

## 演示账号（种子数据）

- 学生：`13800138002`
- 商家 A（档口 1）：`13900000001`；商家 B（档口 2）：`13900000002`
- 管理员：`13900000000`

开发环境（`CAMPUS_DEV_RETURN_CODE=true`）验证码由 `/user/code` 回显并自动回填。

## 已实现三端闭环

- **统一登录**：`/user/code` → `/user/login` → `/user/me`，自动按角色进入 `/student/stalls`、`/merchant/dishes`、`/admin/overview`；401/403 处理与登出。
- **学生 H5**：
  - 点餐：分类切换、档口搜索、档口列表（使用 `CampusStallVO` 的 `stallName/cafeteria/windowNo/score/avgPrice/openHours` 字段）、菜品弹层 + 数量步进 + 备注 + 幂等键下单 → 跳转订单页；
  - 秒杀：输入/快捷选择活动 ID、只读资格预览（库存/时间窗/是否已抢）、立即秒杀返回订单号（大整数无损展示）、失败提示；
  - 订单：状态筛选、分页、明细/金额/状态/备注展示、`status=10 && channel=1` 可取消，秒杀单标明“暂不支持取消”。
- **商家工作台**：菜品分页/新增/编辑（元↔分转换）/上下架/删除；订单分页/状态筛选/接单/拒单/完成。租户隔离由后端强制，前端不传 `shopId`。
- **管理员后台**：看板按用户域/目录域/订单域分组展示，明确显示 `cache`（HIT/MISS）、`generatedAt`、`degraded` 与 `unavailable`/`errors`；缺失域字段显示 `—` 不伪造 0；支持“刷新（走缓存）”与“强制刷新（refresh=true）”；商家绑定/解绑；全平台菜品/订单只读审计。

## 已完成验证

- `npm run build`：`vue-tsc --noEmit` 类型检查 + Vite 生产构建通过（`/portal/` 基路径，产物已部署到网关 `static/portal/` 与根 `portal/`；`dist/` 已在 `.gitignore`）。
- 网关托管冒烟（本机 18080）：`/portal/index.html` 200；`/portal/login`、`/portal/student/stalls`、`/portal/admin/overview` 等前端深链返回 index（由前端 history 路由接管）；`/portal/assets/*.js|css` 200；portal 内无旧下游端口直连与旧 AI 写工具/审批入口。
- **真实浏览器 E2E**（Playwright + 本机 Edge，`npm run e2e`）：**2 passed**（证据 `docs/evidence/p0_e2e_smoke_report.txt`）：
  1. portal 静态托管、history 深链刷新与登录页可用；
  2. 三端核心闭环：学生登录 → 川香小炒下单（备注 `e2e-smoke-*`）→ 秒杀页预览 → 商家 A 接单/完成 → 管理员看板（数据完整、强制刷新）/商家管理/菜品审计/订单审计；全程断言无 JS 异常、无失败请求/响应、无控制台错误。
- 早期开发代理契约冒烟（Vite 5173）也通过，结构与前端类型一致，测试 token 已清理。

## 技术说明与已知边界

- **雪花订单号精度**：后端 `Long orderId` 为 18~19 位数字，超过 JS `Number.MAX_SAFE_INTEGER`。`http.ts` 用 `json-bigint({ storeAsString: true })` 把大整数解析为字符串，其余普通数字保持 number，避免订单号展示/取消请求 URL 丢精度。
- **E2E 范围**：冒烟级覆盖三端核心闭环与浏览器错误断言，不是全量回归；E2E 会在库中创建 `remark` 以 `e2e-smoke-` 开头的普通订单并流转到已完成（保留审计，不自动删除），重复运行会新增测试订单；秒杀页只做只读预览，不消耗种子秒杀库存。
- **未做**：ECharts 图表、秒杀倒计时/订单轮询、商家入驻/图片上传、D6 AI 导购页；前端尚未提交 git。
- 打包体积较大（同时引入 Element Plus 与 Vant 全量注册），后续可改为按需自动导入优化。
