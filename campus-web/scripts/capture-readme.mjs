/**
 * 捕获 README 展示截图（真实运行页面，不伪造图片）：
 * - 学生 H5：档口列表、菜品下单弹层（移动视口）
 * - 商家工作台：菜品管理（桌面视口）
 * - 管理员后台：平台数据看板（桌面视口）
 *
 * 用法（需整套服务已启动）：
 *   cd campus-web
 *   npm.cmd run screenshots
 * 可选环境变量：E2E_BASE_URL（默认 http://127.0.0.1:18080）、E2E_CHANNEL（默认 msedge）
 */
import { expect, chromium } from '@playwright/test'
import { mkdir } from 'node:fs/promises'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const BASE_URL = process.env.E2E_BASE_URL || 'http://127.0.0.1:18080'
const CHANNEL = process.env.E2E_CHANNEL || 'msedge'
const OUT_DIR = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../docs/images')

async function loginAs(page, phone) {
  await page.goto('/portal/index.html')
  await expect(page.locator('#phone')).toBeVisible()
  await page.locator('.demo-chip', { hasText: phone }).click()
  await expect(page.locator('#phone')).toHaveValue(phone)
  await page.getByRole('button', { name: '获取验证码' }).click()
  await expect(page.locator('#code')).toHaveValue(/^\d{6}$/)
  await page.getByRole('button', { name: '登录', exact: true }).click()
}

async function captureDesktop(browser, { phone, url, ready, file, fullPage = false }) {
  const ctx = await browser.newContext({
    baseURL: BASE_URL,
    viewport: { width: 1440, height: 900 },
    locale: 'zh-CN',
  })
  const page = await ctx.newPage()
  await loginAs(page, phone)
  await expect(page).toHaveURL(new RegExp(url))
  await ready(page)
  await page.waitForTimeout(500)
  await page.screenshot({ path: path.join(OUT_DIR, file), fullPage, animations: 'disabled' })
  console.log(`captured ${file}`)
  await ctx.close()
}

const browser = await chromium.launch({ channel: CHANNEL, headless: true })
try {
  await mkdir(OUT_DIR, { recursive: true })

  // ---------------- 学生 H5（移动视口） ----------------
  {
    const ctx = await browser.newContext({
      baseURL: BASE_URL,
      viewport: { width: 390, height: 844 },
      deviceScaleFactor: 2,
      locale: 'zh-CN',
    })
    const page = await ctx.newPage()
    await loginAs(page, '13800138002')
    await expect(page).toHaveURL(/\/portal\/student\/stalls$/)
    await expect(page.locator('.stall-card').first()).toBeVisible()
    await page.waitForTimeout(500)
    await page.screenshot({ path: path.join(OUT_DIR, 'student-stalls.png'), animations: 'disabled' })
    console.log('captured student-stalls.png')

    const stallCard = page.locator('.stall-card', { hasText: '川香小炒' }).first()
    await stallCard.getByRole('button', { name: '查看菜品 / 点餐' }).click()
    const dishRow = page.locator('.dish-row', { hasText: '鱼香肉丝盖饭' }).first()
    await expect(dishRow).toBeVisible()
    await dishRow.locator('.van-stepper__plus').click()
    await page.locator('.order-bar input').fill('少辣，不要香菜')
    await page.waitForTimeout(300)
    await page.screenshot({ path: path.join(OUT_DIR, 'student-dish-popup.png'), animations: 'disabled' })
    console.log('captured student-dish-popup.png')
    await ctx.close()
  }

  // ---------------- 商家工作台 ----------------
  await captureDesktop(browser, {
    phone: '13900000001',
    url: '/portal/merchant/dishes$',
    ready: async (page) => {
      await expect(page.getByRole('heading', { name: '菜品管理' })).toBeVisible()
      await expect(page.locator('.el-table__body tr').first()).toBeVisible()
    },
    file: 'merchant-dishes.png',
  })

  // ---------------- 管理员后台 ----------------
  await captureDesktop(browser, {
    phone: '13900000000',
    url: '/portal/admin/overview$',
    ready: async (page) => {
      await expect(page.getByRole('heading', { name: '平台数据看板' })).toBeVisible()
      await expect(page.locator('.meta-bar')).toContainText('数据完整')
      await expect(page.getByText('订单域（order-service）')).toBeVisible()
    },
    file: 'admin-overview.png',
    fullPage: true,
  })
} finally {
  await browser.close()
}
