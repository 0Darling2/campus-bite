import { expect, test, type Browser, type BrowserContext, type Page, type Response } from '@playwright/test'

const BASE_URL = process.env.E2E_BASE_URL || 'http://127.0.0.1:18080'

const ACCOUNTS = {
  student: { phone: '13800138002', label: '学生' },
  merchantA: { phone: '13900000001', label: '商家 A' },
  admin: { phone: '13900000000', label: '管理员' },
}

interface Monitors {
  pageErrors: string[]
  badResponses: string[]
  failedRequests: string[]
  consoleErrors: string[]
}

function attachMonitors(page: Page): Monitors {
  const m: Monitors = { pageErrors: [], badResponses: [], failedRequests: [], consoleErrors: [] }
  page.on('pageerror', (err) => m.pageErrors.push(err.message))
  page.on('response', (res: Response) => {
    const url = res.url()
    if (res.status() >= 400 && !url.endsWith('/favicon.ico')) {
      m.badResponses.push(`${res.status()} ${res.request().method()} ${url}`)
    }
  })
  page.on('requestfailed', (req) => {
    if (!req.url().endsWith('/favicon.ico')) {
      m.failedRequests.push(`${req.method()} ${req.url()} :: ${req.failure()?.errorText || 'failed'}`)
    }
  })
  page.on('console', (msg) => {
    if (msg.type() === 'error') {
      const text = msg.text()
      const loc = msg.location().url || ''
      if (!text.includes('favicon.ico') && !loc.endsWith('/favicon.ico')) {
        m.consoleErrors.push(`${text}${loc ? ` @ ${loc}` : ''}`)
      }
    }
  })
  return m
}

function assertNoBrowserIssues(m: Monitors) {
  expect(m.pageErrors, `未捕获 JS 异常: ${m.pageErrors.join(' | ')}`).toEqual([])
  expect(m.badResponses, `失败的网络响应: ${m.badResponses.join(' | ')}`).toEqual([])
  expect(m.failedRequests, `失败的请求: ${m.failedRequests.join(' | ')}`).toEqual([])
  expect(m.consoleErrors, `控制台错误: ${m.consoleErrors.join(' | ')}`).toEqual([])
}

async function openRolePage(
  browser: Browser,
  viewport: { width: number; height: number } = { width: 1440, height: 900 },
): Promise<{ ctx: BrowserContext; page: Page; monitors: Monitors }> {
  const ctx = await browser.newContext({ baseURL: BASE_URL, viewport, locale: 'zh-CN' })
  const page = await ctx.newPage()
  const monitors = attachMonitors(page)
  return { ctx, page, monitors }
}

/** 通过统一登录页真实交互登录：点演示账号 → 获取验证码（自动回填）→ 登录 */
async function loginAs(page: Page, phone: string) {
  await expect(page.locator('#phone')).toBeVisible()
  await page.locator('.demo-chip', { hasText: phone }).click()
  await expect(page.locator('#phone')).toHaveValue(phone)

  await page.getByRole('button', { name: '获取验证码' }).click()
  await expect(page.locator('#code')).toHaveValue(/^\d{6}$/)
  await expect(page.locator('.hint')).toContainText('验证码已发送')

  await page.getByRole('button', { name: '登录', exact: true }).click()
}

test.describe('校园食刻 P0 真实浏览器冒烟', () => {
  test('portal 静态托管、history 深链与登录页可用', async ({ browser }) => {
    const { ctx, page, monitors } = await openRolePage(browser)

    // 直接刷新前端深链：网关应回退到 /portal/index.html，再由前端路由守卫送回登录页
    const resp = await page.goto('/portal/student/stalls')
    expect(resp?.status()).toBe(200)
    await expect(page).toHaveURL(/\/portal\/login/)
    await expect(page.getByRole('heading', { name: '验证码登录' })).toBeVisible()
    await expect(page.locator('#phone')).toBeVisible()

    // 根入口 / 与 /portal/ 应 302 到 /portal/index.html，随后前端落到登录页
    const respIndex = await page.goto('/portal/index.html')
    expect(respIndex?.status()).toBe(200)
    await expect(page).toHaveURL(/\/portal\/login/)
    await expect(page.getByRole('heading', { name: '验证码登录' })).toBeVisible()

    assertNoBrowserIssues(monitors)
    await ctx.close()
  })

  test('三端核心闭环：学生下单 → 秒杀预览 → 商家接单完成 → 管理员看板/审计', async ({ browser }) => {
    const runId = `e2e-smoke-${Date.now()}`
    const remark = `${runId} 少辣`
    let orderId = ''

    // ---------------- 学生端（移动 H5 视口） ----------------
    {
      const { ctx, page, monitors } = await openRolePage(browser, { width: 390, height: 844 })

      await test.step('学生登录并进入点餐首页', async () => {
        await page.goto('/portal/index.html')
        await expect(page).toHaveURL(/\/portal\/login/)
        await loginAs(page, ACCOUNTS.student.phone)
        await expect(page).toHaveURL(/\/portal\/student\/stalls$/)
        await expect(page.locator('.van-nav-bar__title')).toContainText('校园点餐')
        await expect(page.locator('.stall-card').first()).toBeVisible()
      })

      await test.step('学生选择档口菜品并提交普通订单', async () => {
        const stallCard = page.locator('.stall-card', { hasText: '川香小炒' }).first()
        await expect(stallCard).toBeVisible()
        await stallCard.getByRole('button', { name: '查看菜品 / 点餐' }).click()

        const dishRow = page.locator('.dish-row', { hasText: '鱼香肉丝盖饭' }).first()
        await expect(dishRow).toBeVisible()
        await dishRow.locator('.van-stepper__plus').click()
        await expect(page.locator('.total-price')).toContainText('12.00')

        await page.locator('.order-bar input').fill(remark)
        const submitBtn = page.locator('.order-bar').getByRole('button', { name: '提交订单' })
        await expect(submitBtn).toBeEnabled()
        await submitBtn.click()

        await expect(page).toHaveURL(/\/portal\/student\/orders$/)
        const orderCard = page.locator('.order-card', { hasText: remark }).first()
        await expect(orderCard).toBeVisible()
        await expect(orderCard).toContainText('待接单')
        await expect(orderCard).toContainText('鱼香肉丝盖饭')
        const orderText = await orderCard.locator('.order-id').innerText()
        const match = orderText.match(/(\d{6,})/)
        expect(match, `未能从订单卡片解析订单号：${orderText}`).not.toBeNull()
        orderId = match![1]
      })

      await test.step('学生端秒杀页预览卡片加载', async () => {
        await page.locator('.van-tabbar-item', { hasText: '秒杀' }).click()
        await expect(page).toHaveURL(/\/portal\/student\/seckill$/)
        await expect(page.getByText('活动 #1 当前状态')).toBeVisible()
        await expect(page.getByText('Redis 剩余库存')).toBeVisible()
        await expect(page.locator('.preview-head .status-tag')).toBeVisible()
        await expect(page.locator('.error-box')).toHaveCount(0)
      })

      assertNoBrowserIssues(monitors)
      await ctx.close()
    }

    // ---------------- 商家端 ----------------
    {
      const { ctx, page, monitors } = await openRolePage(browser)

      await test.step('商家登录并进入订单管理', async () => {
        await page.goto('/portal/index.html')
        await expect(page).toHaveURL(/\/portal\/login/)
        await loginAs(page, ACCOUNTS.merchantA.phone)
        await expect(page).toHaveURL(/\/portal\/merchant\/dishes$/)
        await expect(page.getByRole('heading', { name: '菜品管理' })).toBeVisible()
        await expect(page.locator('.el-table__body tr').first()).toBeVisible()

        await page.locator('.el-menu-item', { hasText: '订单管理' }).click()
        await expect(page).toHaveURL(/\/portal\/merchant\/orders$/)
        await expect(page.getByRole('heading', { name: '订单管理' })).toBeVisible()
      })

      await test.step('商家接单并完成学生订单', async () => {
        const row = page.locator('.el-table__body tr', { hasText: orderId }).first()
        await expect(row).toBeVisible()
        await expect(row).toContainText('待接单')
        await expect(row).toContainText(remark)

        await row.getByRole('button', { name: '接单' }).click()
        await expect(row).toContainText('备餐中')
        await expect(row.getByRole('button', { name: '完成' })).toBeVisible()

        await row.getByRole('button', { name: '完成' }).click()
        await expect(row).toContainText('已完成')
      })

      assertNoBrowserIssues(monitors)
      await ctx.close()
    }

    // ---------------- 管理员端 ----------------
    {
      const { ctx, page, monitors } = await openRolePage(browser)

      await test.step('管理员登录并查看看板（完整数据 + 强制刷新）', async () => {
        await page.goto('/portal/index.html')
        await expect(page).toHaveURL(/\/portal\/login/)
        await loginAs(page, ACCOUNTS.admin.phone)
        await expect(page).toHaveURL(/\/portal\/admin\/overview$/)
        await expect(page.getByRole('heading', { name: '平台数据看板' })).toBeVisible()
        await expect(page.locator('.meta-bar')).toContainText('数据完整')
        await expect(page.locator('.meta-bar')).toContainText('缓存：')
        await expect(page.getByText('用户域（user-service）')).toBeVisible()
        await expect(page.getByText('订单域（order-service）')).toBeVisible()
        await expect(page.locator('.el-alert')).toHaveCount(0)

        await page.getByRole('button', { name: '强制刷新（refresh=true）' }).click()
        await expect(page.getByText('（本次为强制刷新）')).toBeVisible()
        await expect(page.locator('.meta-bar')).toContainText('数据完整')
      })

      await test.step('管理员商家管理只读浏览', async () => {
        await page.locator('.el-menu-item', { hasText: '商家管理' }).click()
        await expect(page).toHaveURL(/\/portal\/admin\/merchants$/)
        await expect(page.getByRole('heading', { name: '商家管理' })).toBeVisible()
        const row = page.locator('.el-table__body tr', { hasText: ACCOUNTS.merchantA.phone }).first()
        await expect(row).toBeVisible()
        await expect(row).toContainText('档口1商家')
      })

      await test.step('管理员菜品审计只读浏览', async () => {
        await page.locator('.el-menu-item', { hasText: '菜品审计' }).click()
        await expect(page).toHaveURL(/\/portal\/admin\/dishes$/)
        await expect(page.getByRole('heading', { name: /全平台菜品审计/ })).toBeVisible()
        await expect(page.locator('.el-table__body tr', { hasText: '鱼香肉丝盖饭' }).first()).toBeVisible()
      })

      await test.step('管理员订单审计可见已完成订单', async () => {
        await page.locator('.el-menu-item', { hasText: '订单审计' }).click()
        await expect(page).toHaveURL(/\/portal\/admin\/orders$/)
        await expect(page.getByRole('heading', { name: /全平台订单审计/ })).toBeVisible()
        const row = page.locator('.el-table__body tr', { hasText: orderId }).first()
        await expect(row).toBeVisible()
        await expect(row).toContainText('已完成')
        await expect(row).toContainText(remark)
      })

      assertNoBrowserIssues(monitors)
      await ctx.close()
    }
  })
})
