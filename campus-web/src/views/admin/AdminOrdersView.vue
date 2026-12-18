<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { adminApi } from '@/api'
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

async function loadOrders() {
  loading.value = true
  errorMsg.value = ''
  try {
    const page = await adminApi.orders({
      current: current.value,
      size: size.value,
      status: statusFilter.value,
    })
    orders.value = page.records
    total.value = page.total
  } catch (err) {
    errorMsg.value = errorMessage(err, '订单审计数据加载失败')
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

onMounted(loadOrders)
</script>

<template>
  <div class="admin-page">
    <div class="page-header">
      <h2>全平台订单审计（只读）</h2>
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
        <span class="muted">全平台订单只读视图，经营操作只允许商家本人完成</span>
      </div>

      <el-table v-loading="loading" :data="orders" border stripe>
        <el-table-column label="订单号" min-width="190">
          <template #default="{ row }">
            <span class="order-id">{{ row.orderId }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="shopId" label="档口ID" width="90" />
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
