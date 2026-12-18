import axios, { type AxiosRequestConfig } from 'axios'
import JSONbig from 'json-bigint'
import type { Result } from './types'

/**
 * 后端订单号是 RedisIdWorker 生成的 18~19 位雪花号（超出 JS Number 安全整数范围），
 * 默认 JSON.parse 会丢精度。这里用 json-bigint 把大整数保留为字符串，其它普通数字保持 number，
 * 避免订单号展示/取消订单 URL 出现精度错误。
 */
const JSONBig = JSONbig({ storeAsString: true })

/**
 * 统一请求封装：
 * - baseURL 为空：开发期由 Vite dev proxy 转发到网关，生产期由网关同源静态托管；
 * - 自动带 authorization 登录 token；
 * - 自动生成 X-Request-Id，配合后端网关/公共 RequestIdFilter 形成全链日志关联；
 * - 统一解包 Result<T>：HTTP 2xx 但 success=false 也转为 ApiError，由页面统一提示。
 */
export const TOKEN_KEY = 'campus_web_token'

export const tokenStorage = {
  get(): string {
    return localStorage.getItem(TOKEN_KEY) || ''
  },
  set(token: string): void {
    localStorage.setItem(TOKEN_KEY, token)
  },
  clear(): void {
    localStorage.removeItem(TOKEN_KEY)
  },
}

export class ApiError extends Error {
  status?: number

  constructor(message: string, status?: number) {
    super(message)
    this.name = 'ApiError'
    this.status = status
  }
}

function newRequestId(): string {
  const rand = Math.random().toString(36).slice(2, 8)
  return `web-${Date.now().toString(36)}-${rand}`
}

const client = axios.create({
  baseURL: import.meta.env.VITE_API_BASE || '',
  timeout: 15000,
  transformResponse: [
    (data: unknown) => {
      if (typeof data !== 'string' || data.length === 0) return data
      try {
        return JSONBig.parse(data)
      } catch {
        return data
      }
    },
  ],
})

client.interceptors.request.use((config) => {
  const token = tokenStorage.get()
  if (token) {
    config.headers.set('authorization', token)
  }
  config.headers.set('X-Request-Id', newRequestId())
  return config
})

export async function request<T>(config: AxiosRequestConfig): Promise<T> {
  try {
    const res = await client.request<Result<T>>(config)
    const body = res.data
    if (!body || body.success !== true) {
      throw new ApiError(body?.errorMsg || '请求失败', res.status)
    }
    return body.data
  } catch (err) {
    if (err instanceof ApiError) {
      throw err
    }
    if (axios.isAxiosError(err)) {
      const status = err.response?.status
      const body = err.response?.data as Partial<Result<unknown>> | undefined
      let msg = body?.errorMsg
      if (!msg) {
        if (status === 401) msg = '登录已失效，请重新登录'
        else if (status === 403) msg = '无权限访问该资源'
        else if (status === 404) msg = '接口不存在'
        else if (status === 429) msg = '操作过于频繁，请稍后再试'
        else if (status === 500 || status === 502 || status === 503) msg = '服务暂时不可用，请稍后重试'
        else if (!status) msg = '网络异常，请确认网关已启动'
        else msg = `请求失败（HTTP ${status}）`
      }
      throw new ApiError(msg, status)
    }
    throw err
  }
}

export function errorMessage(err: unknown, fallback = '操作失败'): string {
  if (err instanceof ApiError) return err.message
  if (err instanceof Error) return err.message || fallback
  return fallback
}
