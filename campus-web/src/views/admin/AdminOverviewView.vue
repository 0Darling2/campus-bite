<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { adminApi } from '@/api'
import { errorMessage } from '@/api/http'
import type { Overview } from '@/api/types'
import { yuan } from '@/utils/format'

interface StatItem {
  label: string
  key: keyof Overview
  money?: boolean
}

interface StatGroup {
  title: string
  items: StatItem[]
}

const GROUPS: StatGroup[] = [
  {
    title: '用户域（user-service）',
    items: [
      { label: '学生数', key: 'students' },
      { label: '商家数', key: 'merchants' },
      { label: '管理员数', key: 'admins' },
      { label: '用户总数', key: 'totalUsers' },
    ],
  },
  {
    title: '目录域（catalog-service）',
    items: [
      { label: '档口数', key: 'stalls' },
      { label: '菜品总数', key: 'dishes' },
      { label: '在售菜品', key: 'onSaleDishes' },
      { label: '套餐数', key: 'vouchers' },
      { label: '秒杀活动', key: 'seckillVouchers' },
    ],
  },
  {
    title: '订单域（order-service）',
    items: [
      { label: '订单总数', key: 'orders' },
      { label: '普通订单', key: 'normalOrders' },
      { label: '秒杀订单', key: 'seckillOrders' },
      { label: '内部处理中', key: 'creating' },
      { label: '待接单', key: 'waitingAccept' },
      { label: '备餐中', key: 'preparing' },
      { label: '已完成', key: 'completed' },
      { label: '已取消', key: 'cancelled' },
      { label: '完成金额', key: 'completedAmount', money: true },
    ],
  },
]

const overview = ref<Overview | null>(null)
const loading = ref(false)
const errorMsg = ref('')
const lastRefresh = ref(false)

const unavailableText = computed(() => (overview.value?.unavailable || []).join('、'))
const errorEntries = computed(() =>
  Object.entries(overview.value?.errors || {}).map(([domain, msg]) => ({ domain, msg })),
)

function displayValue(item: StatItem): string {
  const data = overview.value
  if (!data) return '—'
  const raw = data[item.key]
  // 降级时缺失域字段为 undefined：明确显示“暂不可用”，绝不伪造 0
  if (raw === undefined || raw === null) return '—'
  if (item.money) return yuan(Number(raw))
  return String(raw)
}

async function loadOverview(refresh = false) {
  loading.value = true
  errorMsg.value = ''
  lastRefresh.value = refresh
  try {
    overview.value = await adminApi.overview(refresh)
  } catch (err) {
    errorMsg.value = errorMessage(err, '看板加载失败')
    overview.value = null
  } finally {
    loading.value = false
  }
}

onMounted(() => loadOverview(false))
</script>

<template>
  <div class="admin-page">
    <div class="page-header">
      <h2>平台数据看板</h2>
      <div>
        <el-button :loading="loading" @click="loadOverview(false)">刷新（走缓存）</el-button>
        <el-button type="primary" :loading="loading" @click="loadOverview(true)">
          强制刷新（refresh=true）
        </el-button>
      </div>
    </div>

    <el-alert
      v-if="errorMsg"
      :title="errorMsg"
      type="error"
      show-icon
      :closable="false"
      style="margin-bottom: 12px"
    />

    <el-alert
      v-if="overview?.degraded"
      type="warning"
      show-icon
      :closable="false"
      style="margin-bottom: 12px"
      :title="`看板处于部分降级状态：${unavailableText || '部分下游不可用'}`"
    >
      <template #default>
        <div class="degrade-detail">
          <div>不可用域：{{ unavailableText || '未知' }}；其余域数据仍为实时聚合结果，缺失域未伪造 0。</div>
          <div v-for="e in errorEntries" :key="e.domain">· {{ e.domain }}：{{ e.msg }}</div>
        </div>
      </template>
    </el-alert>

    <div v-if="overview" class="meta-bar">
      <el-tag :type="overview.cache === 'HIT' ? 'success' : 'warning'">
        缓存：{{ overview.cache || '—' }}
      </el-tag>
      <el-tag :type="overview.degraded ? 'danger' : 'success'">
        {{ overview.degraded ? '部分降级' : '数据完整' }}
      </el-tag>
      <span class="muted">聚合时间：{{ overview.generatedAt || '—' }}</span>
      <span v-if="lastRefresh" class="muted">（本次为强制刷新）</span>
    </div>

    <div v-loading="loading">
      <el-card v-for="group in GROUPS" :key="group.title" shadow="never" class="group-card">
        <template #header>
          <span class="group-title">{{ group.title }}</span>
        </template>
        <div class="stat-grid">
          <div v-for="item in group.items" :key="item.key" class="stat-item">
            <div class="stat-value">{{ displayValue(item) }}</div>
            <div class="stat-label">{{ item.label }}</div>
          </div>
        </div>
      </el-card>

      <el-empty v-if="!overview && !loading && !errorMsg" description="暂无看板数据" />
    </div>
  </div>
</template>

<style scoped>
.meta-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 12px;
  font-size: 13px;
}

.group-card {
  margin-bottom: 14px;
  border-radius: 10px;
}

.group-title {
  font-weight: 600;
}

.stat-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(150px, 1fr));
  gap: 12px;
}

.stat-item {
  background: #f8fafc;
  border: 1px solid #eef2f7;
  border-radius: 10px;
  padding: 14px 12px;
  text-align: center;
}

.stat-value {
  font-size: 22px;
  font-weight: 700;
  color: #0f172a;
  line-height: 1.3;
  word-break: break-all;
}

.stat-label {
  margin-top: 6px;
  font-size: 12px;
  color: var(--campus-muted);
}

.degrade-detail {
  margin-top: 6px;
  font-size: 12px;
  line-height: 1.7;
  word-break: break-all;
}
</style>
