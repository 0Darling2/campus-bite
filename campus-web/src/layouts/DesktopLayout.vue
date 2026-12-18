<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { roleLabel, useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const isMerchant = computed(() => auth.role === 1)

const menus = computed(() => {
  if (isMerchant.value) {
    return [
      { path: '/merchant/dishes', label: '菜品管理' },
      { path: '/merchant/orders', label: '订单管理' },
    ]
  }
  return [
    { path: '/admin/overview', label: '数据看板' },
    { path: '/admin/merchants', label: '商家管理' },
    { path: '/admin/dishes', label: '菜品审计' },
    { path: '/admin/orders', label: '订单审计' },
  ]
})

const identityText = computed(() => {
  const u = auth.user
  if (!u) return ''
  const shop = u.shopId ? ` · 档口 ${u.shopId}` : ''
  return `${auth.displayName}（${roleLabel(u.role)}${shop}）`
})

async function onLogout() {
  try {
    await ElMessageBox.confirm('确定退出当前账号吗？', '退出登录', {
      confirmButtonText: '退出',
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  await auth.logout()
  ElMessage.success('已退出登录')
  router.replace('/login')
}
</script>

<template>
  <el-container class="desktop-shell">
    <el-aside width="216px" class="aside">
      <div class="brand">
        <div class="brand-logo">校园食刻</div>
        <div class="brand-sub">{{ isMerchant ? '商家工作台' : '管理后台' }}</div>
      </div>
      <el-menu
        :default-active="route.path"
        router
        background-color="#111827"
        text-color="#d1d5db"
        active-text-color="#fb923c"
        class="side-menu"
      >
        <el-menu-item v-for="m in menus" :key="m.path" :index="m.path">
          {{ m.label }}
        </el-menu-item>
      </el-menu>
    </el-aside>

    <el-container>
      <el-header class="topbar">
        <div class="topbar-title">{{ route.meta.title || '校园食刻' }}</div>
        <div class="topbar-right">
          <span class="muted identity">{{ identityText }}</span>
          <el-button link type="danger" @click="onLogout">退出登录</el-button>
        </div>
      </el-header>
      <el-main class="main">
        <router-view />
      </el-main>
    </el-container>
  </el-container>
</template>

<style scoped>
.desktop-shell {
  min-height: 100vh;
}

.aside {
  background: #111827;
  color: #fff;
  display: flex;
  flex-direction: column;
}

.brand {
  padding: 22px 18px 16px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.08);
}

.brand-logo {
  font-size: 20px;
  font-weight: 700;
  letter-spacing: 1px;
  color: #fb923c;
}

.brand-sub {
  margin-top: 4px;
  font-size: 12px;
  color: #9ca3af;
}

.side-menu {
  border-right: none;
  flex: 1;
}

.topbar {
  height: 58px;
  background: #fff;
  border-bottom: 1px solid var(--campus-border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.topbar-title {
  font-size: 16px;
  font-weight: 600;
}

.topbar-right {
  display: flex;
  align-items: center;
  gap: 12px;
}

.identity {
  font-size: 13px;
}

.main {
  background: var(--campus-bg);
  padding: 0;
}
</style>
