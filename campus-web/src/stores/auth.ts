import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { authApi } from '@/api'
import { ApiError, tokenStorage } from '@/api/http'
import type { UserInfo } from '@/api/types'

export function homePath(role?: number | null): string {
  if (role === 0) return '/student/stalls'
  if (role === 1) return '/merchant/dishes'
  if (role === 2) return '/admin/overview'
  return '/login'
}

export function roleLabel(role?: number | null): string {
  if (role === 0) return '学生'
  if (role === 1) return '商家'
  if (role === 2) return '管理员'
  return '未登录'
}

/**
 * 登录态仓库：
 * - token 持久化在 localStorage（key 与旧 portal 不同，便于并行开发共存）；
 * - 角色/档口只在启动后通过 /user/me 从后端取，不信任前端本地写死的角色；
 * - 后端网关与各服务仍会做最终鉴权，前端路由守卫只是 UX 层。
 */
export const useAuthStore = defineStore('auth', () => {
  const token = ref(tokenStorage.get())
  const user = ref<UserInfo | null>(null)

  const isLoggedIn = computed(() => !!token.value)
  const role = computed<number | null>(() => user.value?.role ?? null)
  const displayName = computed(() => user.value?.nickName || (user.value ? `用户${user.value.id}` : '未登录'))

  async function login(phone: string, code: string): Promise<UserInfo> {
    const t = await authApi.login(phone, code)
    token.value = t
    tokenStorage.set(t)
    const me = await authApi.me()
    user.value = me
    return me
  }

  async function fetchMe(): Promise<UserInfo | null> {
    if (!token.value) {
      user.value = null
      return null
    }
    try {
      const me = await authApi.me()
      user.value = me
      return me
    } catch (err) {
      // 401/403 或其它导致登录态无效的错误：清理本地态，交给路由守卫跳登录
      if (err instanceof ApiError && (err.status === 401 || err.status === 403 || err.status === 400)) {
        logoutLocal()
      }
      throw err
    }
  }

  async function logout(): Promise<void> {
    try {
      if (token.value) await authApi.logout()
    } catch {
      // 网络异常也允许本地退出，避免卡在已登录界面
    } finally {
      logoutLocal()
    }
  }

  function logoutLocal(): void {
    token.value = ''
    user.value = null
    tokenStorage.clear()
  }

  return { token, user, isLoggedIn, role, displayName, login, fetchMe, logout, logoutLocal }
})
