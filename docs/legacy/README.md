# 遗留模块与归档说明（非当前演示主链路）

本目录与以下两个模块只用于历史兼容/回归，**不属于当前校园食刻演示与答辩主链路**。
主链路为：

```
campus-web（学生 H5 / 商家 / 管理员） → campus-gateway → user / catalog / order / seckill / admin
```

## 1. `docs/legacy/portal_d5_legacy.html`

- 旧 D5 静态三标签 portal 的归档备份（替换前文件）。
- 已从网关静态目录移出，不再对外托管；当前门户是 `campus-web` 的 `/portal/` 生产构建（位于 `campus-gateway/src/main/resources/static/portal/`，仓库根 `portal/` 同步）。
- 仅用于对照/回退参考，不参与任何 HTTP 路由。

## 2. `campus-legacy`（过渡单体，端口 8090）

- 定位：Strangler 迁移期的过渡单体，只在网关 `legacy-api` / `legacy-agent-tools` 路由上保留尚未迁出的旧接口兼容（例如 `/voucher/list/**`、`/shop/**`、`/blog/**`、旧 `/api/agent/tools/**`、`/api/agent/approvals/**`）。
- 为什么启动脚本还会启动它：`scripts/verify_d1.py` 需要它验证旧接口与角色拦截，`scripts/verify_d4.py` 需要验证旧秒杀入口已下线（404）；网关也仍有少量未迁旧路由指向它。
- 不用于演示：新前端三端（学生/商家/管理员）所有页面均不调用 legacy；旧单体秒杀控制器/监听器已删除，旧秒杀写工具 `POST /api/agent/tools/seckill` 仍存在但无监听器消费，**不能作为秒杀或业务入口**。
- 后续可选 Phase D6 收口时再删除。

## 3. `agent-service`（Python AI 导购 V1，端口 8000）

- 定位：历史 Phase AI V1（FastAPI + DeepSeek Function Calling），保留在仓库作历史背景。
- 不启动：`start-dev.bat` / `scripts/start-dev.ps1` **不会启动它**；新前端门户与 D1–D5 验收脚本都不依赖它。
- 新前端不提供 AI 入口；旧 AI 审批/写工具不对外展示。
- 配置：`agent-service/.env` 可能包含真实 API Key，已被 `.gitignore` 忽略，绝不入库、不打印；仓库仅保留 `.env.example`。
- 后续可选 Phase D6：把 AI 只读导购经网关 `/api/agent/**` 收口，并清理旧写工具/审批接口；不阻塞当前交付。

## 结论

- 演示/答辩只需要：`start-dev.bat` 启动的网关 + 新前端 + 五个新域服务（user/catalog/order/seckill/admin）；legacy 是回归与兼容附属。
- 如果时间有限，README 与答辩说明按此定位介绍即可，不需要把 legacy 或 agent-service 讲成主流程。
