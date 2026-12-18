<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { merchantApi } from '@/api'
import { errorMessage } from '@/api/http'
import type { Dish } from '@/api/types'
import { fenToInput, yuan, yuanToFen } from '@/utils/format'

const dishes = ref<Dish[]>([])
const total = ref(0)
const current = ref(1)
const size = ref(10)
const loading = ref(false)
const errorMsg = ref('')

const dialogVisible = ref(false)
const dialogMode = ref<'create' | 'edit'>('create')
const saving = ref(false)

const form = reactive({
  id: 0,
  name: '',
  priceYuan: '',
  stock: 0,
  categoryId: 1,
  description: '',
  status: 1,
})

function resetForm() {
  form.id = 0
  form.name = ''
  form.priceYuan = ''
  form.stock = 0
  form.categoryId = 1
  form.description = ''
  form.status = 1
}

async function loadDishes() {
  loading.value = true
  errorMsg.value = ''
  try {
    const page = await merchantApi.dishes({ current: current.value, size: size.value })
    dishes.value = page.records
    total.value = page.total
  } catch (err) {
    errorMsg.value = errorMessage(err, '菜品加载失败')
    dishes.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

function onPageChange(page: number) {
  current.value = page
  void loadDishes()
}

function openCreate() {
  dialogMode.value = 'create'
  resetForm()
  dialogVisible.value = true
}

function openEdit(row: Dish) {
  dialogMode.value = 'edit'
  form.id = row.id
  form.name = row.name || ''
  form.priceYuan = fenToInput(row.price)
  form.stock = row.stock ?? 0
  form.categoryId = row.categoryId ?? 1
  form.description = row.description || ''
  form.status = row.status ?? 1
  dialogVisible.value = true
}

async function submitForm() {
  if (!form.name.trim()) {
    ElMessage.warning('请输入菜品名称')
    return
  }
  const priceFen = yuanToFen(form.priceYuan)
  if (!Number.isFinite(priceFen) || priceFen <= 0) {
    ElMessage.warning('请输入正确的价格（元，必须大于 0）')
    return
  }
  if (!Number.isInteger(Number(form.stock)) || Number(form.stock) < 0) {
    ElMessage.warning('库存必须是非负整数')
    return
  }
  if (!Number.isInteger(Number(form.categoryId)) || Number(form.categoryId) <= 0) {
    ElMessage.warning('分类 ID 必须是正整数')
    return
  }
  const payload: Partial<Dish> = {
    name: form.name.trim(),
    price: priceFen,
    stock: Number(form.stock),
    categoryId: Number(form.categoryId),
    description: form.description.trim(),
    status: form.status,
  }
  saving.value = true
  try {
    if (dialogMode.value === 'edit') {
      await merchantApi.updateDish(form.id, payload)
      ElMessage.success('菜品已更新')
    } else {
      const id = await merchantApi.createDish(payload)
      ElMessage.success(`新增成功，菜品 ID：${id}`)
    }
    dialogVisible.value = false
    await loadDishes()
  } catch (err) {
    ElMessage.error(errorMessage(err, '保存失败'))
  } finally {
    saving.value = false
  }
}

async function toggleStatus(row: Dish) {
  const next = row.status === 1 ? 0 : 1
  try {
    await merchantApi.updateDish(row.id, { status: next })
    ElMessage.success(next === 1 ? '已上架' : '已下架')
    await loadDishes()
  } catch (err) {
    ElMessage.error(errorMessage(err, '更新状态失败'))
  }
}

async function removeDish(row: Dish) {
  try {
    await ElMessageBox.confirm(`确定删除菜品“${row.name}”吗？`, '删除菜品', {
      confirmButtonText: '删除',
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  try {
    await merchantApi.deleteDish(row.id)
    ElMessage.success('菜品已删除')
    await loadDishes()
  } catch (err) {
    ElMessage.error(errorMessage(err, '删除失败'))
  }
}

onMounted(loadDishes)
</script>

<template>
  <div class="admin-page">
    <div class="page-header">
      <h2>菜品管理</h2>
      <el-button type="primary" @click="openCreate">新增菜品</el-button>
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
      <el-table v-loading="loading" :data="dishes" border stripe>
        <el-table-column prop="id" label="ID" width="80" />
        <el-table-column prop="name" label="菜品" min-width="160" />
        <el-table-column prop="categoryId" label="分类ID" width="90" />
        <el-table-column label="价格" width="110">
          <template #default="{ row }">{{ yuan(row.price) }}</template>
        </el-table-column>
        <el-table-column prop="stock" label="库存" width="90" />
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="row.status === 1 ? 'success' : 'info'">
              {{ row.status === 1 ? '在售' : '下架' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="description" label="描述" min-width="160" show-overflow-tooltip />
        <el-table-column label="操作" width="230" fixed="right">
          <template #default="{ row }">
            <el-button size="small" @click="openEdit(row)">编辑</el-button>
            <el-button size="small" type="warning" plain @click="toggleStatus(row)">
              {{ row.status === 1 ? '下架' : '上架' }}
            </el-button>
            <el-button size="small" type="danger" plain @click="removeDish(row)">删除</el-button>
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

    <el-dialog v-model="dialogVisible" :title="dialogMode === 'edit' ? '编辑菜品' : '新增菜品'" width="460px">
      <el-form label-width="86px">
        <el-form-item label="菜品名称" required>
          <el-input v-model="form.name" maxlength="40" placeholder="如：香辣鸡腿饭" />
        </el-form-item>
        <el-form-item label="价格（元）" required>
          <el-input v-model="form.priceYuan" placeholder="如 12.50" />
        </el-form-item>
        <el-form-item label="库存" required>
          <el-input-number v-model="form.stock" :min="0" :step="1" />
        </el-form-item>
        <el-form-item label="分类 ID" required>
          <el-input-number v-model="form.categoryId" :min="1" :step="1" />
        </el-form-item>
        <el-form-item label="描述">
          <el-input v-model="form.description" type="textarea" :rows="2" maxlength="100" />
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="form.status">
            <el-radio :value="1">在售</el-radio>
            <el-radio :value="0">下架</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitForm">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>
