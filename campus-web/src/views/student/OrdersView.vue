<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { showConfirmDialog, showFailToast, showSuccessToast } from 'vant'
import { campusApi } from '@/api'
import { errorMessage } from '@/api/http'
import type { Id, OrderVO } from '@/api/types'
import { channelText, formatTime, itemsSummary, orderStatusClass, orderStatusText, yuan } from '@/utils/format'

const STATUS_TABS = [
  { label: '全部', value: '' as const },
  { label: '待接单', value: 10 },
  { label: '备餐中', value: 20 },
  { label: '已完成', value: 30 },
  { label: '已取消', value: 40 },
]

const activeStatus = ref<number | ''>('')
const orders = ref<OrderVO[]>([])
const total = ref(0)
const current = ref(1)
const size = 10
const loading = ref(false)
const errorMsg = ref('')
const cancelingId = ref<string | null>(null)

const pageCount = computed(() => Math.max(1, Math.ceil(total.value / size)))

async function loadOrders() {
  loading.value = true
  errorMsg.value = ''
  try {
    const page = await campusApi.myOrders({ current: current.value, size, status: activeStatus.value })
    orders.value = page.records
    total.value = page.total
  } catch (err) {
    errorMsg.value = errorMessage(err, '订单加载失败')
    orders.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

async function switchStatus(value: number | '') {
  activeStatus.value = value
  current.value = 1
  await loadOrders()
}

async function onPageChange(page: number) {
  current.value = page
  await loadOrders()
}

async function cancelOrder(order: OrderVO) {
  try {
    await showConfirmDialog({
      title: '取消订单',
      message: `确定取消订单 ${order.orderId} 吗？取消后库存将释放。`,
    })
  } catch {
    return
  }
  cancelingId.value = String(order.orderId)
  try {
    await campusApi.cancelOrder(order.orderId as Id)
    showSuccessToast('已取消订单')
    await loadOrders()
  } catch (err) {
    showFailToast(errorMessage(err, '取消失败'))
  } finally {
    cancelingId.value = null
  }
}

onMounted(loadOrders)
</script>

<template>
  <div class="student-page">
    <div class="status-row">
      <button
        v-for="tab in STATUS_TABS"
        :key="String(tab.value)"
        type="button"
        class="status-chip"
        :class="{ active: activeStatus === tab.value }"
        @click="switchStatus(tab.value)"
      >
        {{ tab.label }}
      </button>
      <button type="button" class="refresh-chip" :disabled="loading" @click="loadOrders">
        刷新
      </button>
    </div>

    <div v-if="errorMsg" class="error-box">{{ errorMsg }}</div>
    <div v-if="loading" class="loading-text">正在加载订单…</div>
    <van-empty v-else-if="!orders.length && !errorMsg" description="暂无订单，去点一份好吃的吧" />

    <div v-for="order in orders" :key="String(order.orderId)" class="card order-card">
      <div class="order-head">
        <div class="order-id">订单号：{{ order.orderId }}</div>
        <span class="status-tag" :class="orderStatusClass(order.status)">
          {{ orderStatusText(order.status) }}
        </span>
      </div>
      <div class="order-meta">
        <span class="channel-tag" :class="{ seckill: order.channel === 2 }">
          {{ channelText(order.channel) }}
        </span>
        <span>档口 {{ order.shopId }}</span>
        <span v-if="order.createTime">· {{ formatTime(order.createTime) }}</span>
      </div>
      <div class="order-items">{{ itemsSummary(order) }}</div>
      <div v-if="order.remark" class="order-remark">备注：{{ order.remark }}</div>
      <div v-if="order.cancelReason" class="order-cancel-reason">
        {{ order.status === 40 ? '取消原因' : '说明' }}：{{ order.cancelReason }}
      </div>
      <div class="order-foot">
        <div>
          <span class="muted small">合计 </span>
          <span class="price">{{ yuan(order.amount) }}</span>
        </div>
        <van-button
          v-if="order.status === 10 && order.channel === 1"
          size="small"
          type="danger"
          plain
          round
          :loading="cancelingId === String(order.orderId)"
          @click="cancelOrder(order)"
        >
          取消订单
        </van-button>
        <span v-else-if="order.status === 10 && order.channel === 2" class="muted small">
          秒杀单暂不支持取消
        </span>
      </div>
    </div>

    <div v-if="pageCount > 1" class="pager">
      <van-pagination
        v-model="current"
        :page-count="pageCount"
        mode="simple"
        @change="onPageChange"
      />
    </div>
  </div>
</template>

<style scoped>
.status-row {
  display: flex;
  gap: 8px;
  overflow-x: auto;
  padding-bottom: 10px;
  align-items: center;
}

.status-chip,
.refresh-chip {
  flex: none;
  border: 1px solid var(--campus-border);
  background: #fff;
  color: #475569;
  border-radius: 999px;
  padding: 6px 13px;
  font-size: 13px;
  cursor: pointer;
}

.status-chip.active {
  border-color: var(--campus-primary);
  background: #fff7ed;
  color: #c2410c;
  font-weight: 600;
}

.refresh-chip {
  margin-left: auto;
  color: #2563eb;
  border-color: #bfdbfe;
  background: #eff6ff;
}

.loading-text {
  padding: 24px 0;
  text-align: center;
  color: var(--campus-muted);
  font-size: 13px;
}

.error-box {
  margin-bottom: 12px;
  padding: 10px 12px;
  border-radius: 8px;
  background: #fef2f2;
  color: #b91c1c;
  font-size: 13px;
}

.order-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}

.order-id {
  font-size: 12px;
  color: #475569;
  word-break: break-all;
  line-height: 1.5;
}

.order-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 8px;
  font-size: 12px;
  color: var(--campus-muted);
}

.channel-tag {
  padding: 1px 7px;
  border-radius: 4px;
  background: #e0f2fe;
  color: #0369a1;
  font-size: 11px;
}

.channel-tag.seckill {
  background: #ffedd5;
  color: #c2410c;
}

.order-items {
  margin-top: 8px;
  font-size: 14px;
  line-height: 1.6;
}

.order-remark,
.order-cancel-reason {
  margin-top: 4px;
  font-size: 12px;
  color: var(--campus-muted);
}

.order-foot {
  margin-top: 10px;
  padding-top: 8px;
  border-top: 1px solid #f1f5f9;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.small {
  font-size: 12px;
}
</style>
