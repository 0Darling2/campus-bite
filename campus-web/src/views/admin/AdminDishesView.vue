<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { adminApi } from '@/api'
import { errorMessage } from '@/api/http'
import type { AdminDishRow } from '@/api/types'
import { yuan } from '@/utils/format'

const dishes = ref<AdminDishRow[]>([])
const keyword = ref('')
const loading = ref(false)
const errorMsg = ref('')

const filtered = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return dishes.value
  return dishes.value.filter((d) => {
    const text = `${d.id} ${d.shop_id} ${d.stall_name || ''} ${d.name}`.toLowerCase()
    return text.includes(kw)
  })
})

const onSaleCount = computed(() => dishes.value.filter((d) => d.status === 1).length)

async function loadDishes() {
  loading.value = true
  errorMsg.value = ''
  try {
    dishes.value = await adminApi.dishes()
  } catch (err) {
    errorMsg.value = errorMessage(err, '菜品审计数据加载失败')
    dishes.value = []
  } finally {
    loading.value = false
  }
}

onMounted(loadDishes)
</script>

<template>
  <div class="admin-page">
    <div class="page-header">
      <h2>全平台菜品审计（只读）</h2>
      <el-button @click="loadDishes">刷新</el-button>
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
        <el-input v-model="keyword" placeholder="按菜品/档口/ID 过滤" style="width: 240px" clearable />
        <span class="muted">
          共 {{ dishes.length }} 条，在售 {{ onSaleCount }} 条（管理员只读审计，不直接改商家菜品）
        </span>
      </div>

      <el-table v-loading="loading" :data="filtered" border stripe>
        <el-table-column prop="id" label="菜品ID" width="90" />
        <el-table-column prop="shop_id" label="档口ID" width="90" />
        <el-table-column prop="stall_name" label="档口名" min-width="150" />
        <el-table-column prop="name" label="菜品名" min-width="160" />
        <el-table-column label="价格" width="110">
          <template #default="{ row }">{{ yuan(row.price) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="row.status === 1 ? 'success' : 'info'">
              {{ row.status === 1 ? '在售' : '下架' }}
            </el-tag>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>
