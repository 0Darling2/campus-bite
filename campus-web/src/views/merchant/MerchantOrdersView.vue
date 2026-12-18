<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { merchantApi } from '@/api'
import { errorMessage } from '@/api/http'
import type { OrderVO } from '@/api/types'
import {
  channelText,
  formatTime,
  itemsSummary,
  orderStatusText,
  orderTagType,
  yuan,
} from '@/utils/format'

const STATUS_OPTIONS = [
  { label: '全部', value: '' as const },
  { label: '待接单', value: 10 },
  { label: '备餐中', value: 20 },
  { label: '已完成', value: 30 },
  { label: '已取消', value: 40 },
]

const orders = ref<OrderVO[]>([])
const total = ref(0)
const current = ref(1)
const size = ref(10)
const statusFilter = ref<number | ''>('')
const loading = ref(false)
const errorMsg = ref('')
const actingId = ref<string | null>(null)

async function loadOrders() {
  loading.value = true
  errorMsg.value = ''
  try {
    const page = await merchantApi.orders({
      current: current.value,
      size: size.value,
      status: statusFilter.value,
    })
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

function onFilterChange() {
  current.value = 1
  void loadOrders()
}

function onPageChange(page: number) {
  current.value = page
  void loadOrders()
}

async function doAction(order: OrderVO, action: 'accept' | 'reject' | 'complete') {
  const labels: Record<string, string> = { accept: '接单', reject: '拒单', complete: '完成' }
  if (action === 'reject') {
    try {
      await ElMessageBox.confirm(
        `确定拒绝订单 ${order.orderId} 吗？拒单后会通知 catalog 释放库存。`,
        '商家拒单',
        { confirmButtonText: '拒单', cancelButtonText: '取消', type: 'warning' },
      )
    } catch {
      return
    }
  }
  actingId.value = String(order.orderId)
  try {
    if (action === 'accept') await merchantApi.acceptOrder(order.orderId)
    else if (action === 'reject') await merchantApi.rejectOrder(order.orderId, '商家拒单')
    else await merchantApi.completeOrder(order.orderId)
    ElMessage.success(`${labels[action]}成功`)
    await loadOrders()
  } catch (err) {
    ElMessage.error(errorMessage(err, `${labels[action]}失败`))
  } finally {
    actingId.value = null
  }
}

onMounted(loadOrders)
</script>

<template>
  <div class="admin-page">
    <div class="page-header">
      <h2>订单管理</h2>
      <el-button @click="loadOrders">刷新</el-button>
    </div>

    <el-alert
      v-if="errorMsg"
      :title="errorMsg"
      type="error"
      show-icon
      :closable="false"
      style="margin-bottom: 12px"
    />

    <el-card shadow="never">
      <div class="toolbar">
        <span class="muted">状态筛选</span>
        <el-select v-model="statusFilter" style="width: 140px" @change="onFilterChange">
          <el-option v-for="opt in STATUS_OPTIONS" :key="String(opt.value)" :label="opt.label" :value="opt.value" />
        </el-select>
        <span class="muted">（仅展示当前商家档口订单，租户隔离由后端强制）</span>
      </div>

      <el-table v-loading="loading" :data="orders" border stripe>
        <el-table-column label="订单号" min-width="190">
          <template #default="{ row }">
            <span class="order-id">{{ row.orderId }}</span>
          </template>
        </el-table-column>
        <el-table-column label="渠道" width="80">
          <template #default="{ row }">{{ channelText(row.channel) }}</template>
        </el-table-column>
        <el-table-column label="明细" min-width="200" show-overflow-tooltip>
          <template #default="{ row }">{{ itemsSummary(row) }}</template>
        </el-table-column>
        <el-table-column label="金额" width="100">
          <template #default="{ row }">{{ yuan(row.amount) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="96">
          <template #default="{ row }">
            <el-tag :type="orderTagType(row.status)">{{ orderStatusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="remark" label="备注" min-width="120" show-overflow-tooltip />
        <el-table-column label="下单时间" width="170">
          <template #default="{ row }">{{ formatTime(row.createTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="190" fixed="right">
          <template #default="{ row }">
            <template v-if="row.status === 10">
              <el-button
                size="small"
                type="primary"
                :loading="actingId === String(row.orderId)"
                @click="doAction(row, 'accept')"
              >
                接单
              </el-button>
              <el-button
                size="small"
                type="danger"
                plain
                :loading="actingId === String(row.orderId)"
                @click="doAction(row, 'reject')"
              >
                拒单
              </el-button>
            </template>
            <el-button
              v-else-if="row.status === 20"
              size="small"
              type="success"
              :loading="actingId === String(row.orderId)"
              @click="doAction(row, 'complete')"
            >
              完成
            </el-button>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
      </el-table>

      <div class="pager">
        <el-pagination
          v-model:current-page="current"
          :page-size="size"
          :total="total"
          layout="total, prev, pager, next"
          @current-change="onPageChange"
        />
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.order-id {
  font-size: 12px;
  word-break: break-all;
}
</style>
