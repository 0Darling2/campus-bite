import { defineConfig } from '@playwright/test'

/**
 * 真实浏览器 E2E 冒烟配置：
 * - 直接访问网关托管的新 portal（生产构建，/portal/ 基路径），不再走 Vite 开发代理；
 * - 使用本机已安装的 Edge（channel: 'msedge'），不额外下载 Playwright 浏览器；
 * - 可用 E2E_BASE_URL 覆盖网关地址，E2E_CHANNEL 覆盖浏览器通道（如 chrome）。
 */
const baseURL = process.env.E2E_BASE_URL || 'http://127.0.0.1:18080'
const channel = process.env.E2E_CHANNEL || 'msedge'

export default defineConfig({
  testDir: './e2e',
  timeout: 90_000,
  expect: { timeout: 12_000 },
  fullyParallel: false,
  workers: 1,
  retries: 0,
  reporter: [
    ['list'],
    ['html', { open: 'never', outputFolder: 'playwright-report' }],
  ],
  use: {
    baseURL,
    channel,
    headless: true,
    viewport: { width: 1440, height: 900 },
    locale: 'zh-CN',
    actionTimeout: 12_000,
    navigationTimeout: 25_000,
    screenshot: 'only-on-failure',
    trace: 'retain-on-failure',
  },
})
