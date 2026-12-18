import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { homePath, useAuthStore } from '@/stores/auth'

/**
 * 路由结构：
 * - /login 统一登录页；
 * - /student/** 使用移动端 Vant 布局（MobileLayout），仅 role=0；
 * - /merchant/** 使用桌面端 Element Plus 布局（DesktopLayout），仅 role=1；
 * - /admin/**   使用桌面端 Element Plus 布局（DesktopLayout），仅 role=2。
 * 守卫只负责 UX 跳转：真正的权限由网关预检 + 各服务 @RequireRole 双重校验。
 */
const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'login',
    component: () => import('@/views/LoginView.vue'),
    meta: { public: true, title: '登录' },
  },
  {
    path: '/student',
    component: () => import('@/layouts/MobileLayout.vue'),
    redirect: '/student/stalls',
    meta: { requiresAuth: true, role: 0 },
    children: [
      {
        path: 'stalls',
        name: 'student-stalls',
        component: () => import('@/views/student/StallsView.vue'),
        meta: { title: '校园点餐' },
      },
      {
        path: 'seckill',
        name: 'student-seckill',
        component: () => import('@/views/student/SeckillView.vue'),
        meta: { title: '限时秒杀' },
      },
      {
        path: 'orders',
        name: 'student-orders',
        component: () => import('@/views/student/OrdersView.vue'),
        meta: { title: '我的订单' },
      },
    ],
  },
  {
    path: '/merchant',
    component: () => import('@/layouts/DesktopLayout.vue'),
    redirect: '/merchant/dishes',
    meta: { requiresAuth: true, role: 1 },
    children: [
      {
        path: 'dishes',
        name: 'merchant-dishes',
        component: () => import('@/views/merchant/MerchantDishesView.vue'),
        meta: { title: '菜品管理' },
      },
      {
        path: 'orders',
        name: 'merchant-orders',
        component: () => import('@/views/merchant/MerchantOrdersView.vue'),
        meta: { title: '订单管理' },
      },
    ],
  },
  {
    path: '/admin',
    component: () => import('@/layouts/DesktopLayout.vue'),
    redirect: '/admin/overview',
    meta: { requiresAuth: true, role: 2 },
    children: [
      {
        path: 'overview',
        name: 'admin-overview',
        component: () => import('@/views/admin/AdminOverviewView.vue'),
        meta: { title: '平台数据看板' },
      },
      {
        path: 'merchants',
        name: 'admin-merchants',
        component: () => import('@/views/admin/AdminMerchantsView.vue'),
        meta: { title: '商家管理' },
      },
      {
        path: 'dishes',
        name: 'admin-dishes',
        component: () => import('@/views/admin/AdminDishesView.vue'),
        meta: { title: '全平台菜品审计' },
      },
      {
        path: 'orders',
        name: 'admin-orders',
        component: () => import('@/views/admin/AdminOrdersView.vue'),
        meta: { title: '全平台订单审计' },
      },
    ],
  },
  { path: '/', redirect: '/login' },
  { path: '/:pathMatch(.*)*', redirect: '/login' },
]

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes,
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()

  // 公开页：已登录访问 /login 时直接送回对应角色首页
  if (to.meta.public) {
    if (to.path === '/login' && auth.token) {
      try {
        if (!auth.user) await auth.fetchMe()
        if (auth.user) return homePath(auth.user.role)
      } catch {
        // token 失效：视作未登录，留在登录页
      }
    }
    return true
  }

  if (!auth.token) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  if (!auth.user) {
    try {
      await auth.fetchMe()
    } catch {
      return { path: '/login', query: { redirect: to.fullPath } }
    }
  }

  const requiredRole = to.matched.find((r) => r.meta.role !== undefined)?.meta.role as number | undefined
  if (requiredRole !== undefined && auth.user?.role !== requiredRole) {
    return homePath(auth.user?.role)
  }
  return true
})

export default router
