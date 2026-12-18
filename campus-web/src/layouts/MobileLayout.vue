<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { showConfirmDialog, showToast } from 'vant'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const title = computed(() => (route.meta.title as string) || '校园食刻')
const fullTitle = computed(() =>
  auth.user ? `${title.value} · ${auth.displayName}` : title.value,
)

async function onLogout() {
  try {
    await showConfirmDialog({ title: '退出登录', message: '确定要退出当前账号吗？' })
  } catch {
    return
  }
  await auth.logout()
  showToast('已退出登录')
  router.replace('/login')
}
</script>

<template>
  <div class="mobile-shell">
    <van-nav-bar :title="fullTitle" fixed placeholder>
      <template #right>
        <span class="nav-logout" @click="onLogout">退出</span>
      </template>
    </van-nav-bar>

    <main class="mobile-content">
      <router-view />
    </main>

    <van-tabbar route fixed placeholder active-color="#ea580c" inactive-color="#64748b">
      <van-tabbar-item to="/student/stalls" icon="shop-o">点餐</van-tabbar-item>
      <van-tabbar-item to="/student/seckill" icon="fire-o">秒杀</van-tabbar-item>
      <van-tabbar-item to="/student/orders" icon="orders-o">订单</van-tabbar-item>
    </van-tabbar>
  </div>
</template>

<style scoped>
.mobile-shell {
  min-height: 100vh;
  max-width: 680px;
  margin: 0 auto;
  background: var(--campus-bg);
  box-shadow: 0 0 24px rgba(15, 23, 42, 0.06);
}

.mobile-content {
  min-height: calc(100vh - 46px);
  padding-bottom: 12px;
}

.nav-logout {
  font-size: 14px;
  color: #ea580c;
  cursor: pointer;
}
</style>
