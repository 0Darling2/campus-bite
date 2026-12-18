<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '@/api'
import { errorMessage } from '@/api/http'
import type { AdminMerchantRow } from '@/api/types'

const merchants = ref<AdminMerchantRow[]>([])
const loading = ref(false)
const errorMsg = ref('')
const binding = ref(false)

const bindForm = reactive({
  phone: '',
  shopId: 1,
})

async function loadMerchants() {
  loading.value = true
  errorMsg.value = ''
  try {
    merchants.value = await adminApi.merchants()
  } catch (err) {
    errorMsg.value = errorMessage(err, '商家列表加载失败')
    merchants.value = []
  } finally {
    loading.value = false
  }
}

async function bindMerchant() {
  const phone = bindForm.phone.trim()
  if (!/^1\d{10}$/.test(phone)) {
    ElMessage.warning('请输入 11 位手机号')
    return
  }
  if (!Number.isInteger(Number(bindForm.shopId)) || Number(bindForm.shopId) <= 0) {
    ElMessage.warning('档口 ID 必须是正整数')
    return
  }
  binding.value = true
  try {
    await adminApi.bindMerchant(phone, Number(bindForm.shopId))
    ElMessage.success('绑定成功，该账号已同步为商家身份')
    bindForm.phone = ''
    await loadMerchants()
  } catch (err) {
    ElMessage.error(errorMessage(err, '绑定失败'))
  } finally {
    binding.value = false
  }
}

async function unbindMerchant(row: AdminMerchantRow) {
  try {
    await ElMessageBox.confirm(
      `确定解绑商家 ${row.nick_name || row.id}（${row.phone || ''}）吗？解绑后该账号恢复为学生身份。`,
      '解绑商家',
      { confirmButtonText: '解绑', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return
  }
  try {
    await adminApi.unbindMerchant(row.id)
    ElMessage.success('已解绑为普通学生')
    await loadMerchants()
  } catch (err) {
    ElMessage.error(errorMessage(err, '解绑失败'))
  }
}

onMounted(loadMerchants)
</script>

<template>
  <div class="admin-page">
    <div class="page-header">
      <h2>商家管理</h2>
      <el-button @click="loadMerchants">刷新</el-button>
    </div>

    <el-alert
      v-if="errorMsg"
      :title="errorMsg"
      type="error"
      show-icon
      :closable="false"
      style="margin-bottom: 12px"
    />

    <el-card shadow="never" style="margin-bottom: 14px">
      <div class="toolbar">
        <span class="muted">绑定已有账号为某档口商家：</span>
        <el-input
          v-model="bindForm.phone"
          placeholder="手机号"
          maxlength="11"
          style="width: 180px"
          clearable
        />
        <span class="muted">→ 档口 ID</span>
        <el-input-number v-model="bindForm.shopId" :min="1" :step="1" />
        <el-button type="primary" :loading="binding" @click="bindMerchant">绑定商家</el-button>
      </div>
      <div class="muted tip">
        绑定/解绑由 user-service 完成身份变更并同步活跃 token，网关下一次请求立即按新角色放行或拦截。
      </div>
    </el-card>

    <el-card shadow="never">
      <el-table v-loading="loading" :data="merchants" border stripe>
        <el-table-column prop="id" label="用户ID" width="100" />
        <el-table-column prop="phone" label="手机号" width="140" />
        <el-table-column prop="nick_name" label="昵称" min-width="150" />
        <el-table-column prop="shop_id" label="档口ID" width="100">
          <template #default="{ row }">{{ row.shop_id ?? '—' }}</template>
        </el-table-column>
        <el-table-column prop="stall_name" label="档口名" min-width="150">
          <template #default="{ row }">{{ row.stall_name || '—' }}</template>
        </el-table-column>
        <el-table-column label="操作" width="120" fixed="right">
          <template #default="{ row }">
            <el-button size="small" type="danger" plain @click="unbindMerchant(row)">解绑</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<style scoped>
.toolbar {
  margin-bottom: 8px;
}

.tip {
  font-size: 12px;
}
</style>
