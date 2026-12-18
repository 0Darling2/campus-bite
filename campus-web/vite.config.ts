import { defineConfig, loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'
import { fileURLToPath, URL } from 'node:url'

/**
 * Vite 配置（D6.5 前端工程化 MVP）
 * - 开发期所有 /user、/campus、/merchant、/admin、/voucher-order 请求通过 dev proxy 转发到统一网关，
 *   前端代码里不出现任何下游服务端口，避免旧直连架构残留。
 * - 默认网关地址 http://127.0.0.1:8080；本机 8080 被占用时可在 .env.development 或命令行设置
 *   VITE_GATEWAY_TARGET=http://127.0.0.1:18080。
 * - 构建产物默认 base=/，后续替换网关 portal 时用 VITE_BASE_PATH=/portal/ 产出静态文件。
 */
export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')
  const gatewayTarget = env.VITE_GATEWAY_TARGET || 'http://127.0.0.1:8080'
  const basePath = env.VITE_BASE_PATH || '/'
  const proxyPrefixes = ['/user', '/campus', '/merchant', '/admin', '/voucher-order', '/api/agent']

  const proxy: Record<
    string,
    {
      target: string
      changeOrigin: boolean
      configure?: (proxy: any) => void
    }
  > = {}
  for (const prefix of proxyPrefixes) {
    proxy[prefix] = {
      target: gatewayTarget,
      changeOrigin: true,
      // 浏览器访问 Vite 开发服务器时 Origin 是 http://127.0.0.1:5173，
      // 不在网关默认 CORS 白名单内会被网关直接 403。这里在 dev proxy 转发时
      // 把 Origin 改写为网关自身地址，等价于“同源开发代理”，不修改业务网关安全配置。
      configure: (proxyServer) => {
        proxyServer.on('proxyReq', (proxyReq: any) => {
          proxyReq.setHeader('origin', gatewayTarget)
        })
      },
    }
  }

  return {
    base: basePath,
    plugins: [vue()],
    resolve: {
      alias: {
        '@': fileURLToPath(new URL('./src', import.meta.url)),
      },
    },
    server: {
      port: 5173,
      proxy,
    },
    build: {
      outDir: 'dist',
      chunkSizeWarningLimit: 1500,
    },
  }
})
