<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showFailToast, showSuccessToast, showToast } from 'vant'
import { campusApi } from '@/api'
import { errorMessage } from '@/api/http'
import type { Dish, ShopType, Stall } from '@/api/types'
import { newIdempotencyKey, yuan } from '@/utils/format'

const router = useRouter()

const categories = ref<ShopType[]>([])
const activeCategory = ref<number>(1)
const keyword = ref('')
const stalls = ref<Stall[]>([])
const loading = ref(false)
const errorMsg = ref('')

const showDishes = ref(false)
const currentStall = ref<Stall | null>(null)
const dishes = ref<Dish[]>([])
const popupLoading = ref(false)
const popupError = ref('')
const cart = ref<Record<number, number>>({})
const remark = ref('')
const submitting = ref(false)

const totalCount = computed(() =>
  dishes.value.reduce((sum, dish) => sum + (cart.value[dish.id] || 0), 0),
)
const totalFen = computed(() =>
  dishes.value.reduce((sum, dish) => sum + (cart.value[dish.id] || 0) * (dish.price || 0), 0),
)

async function loadCategories() {
  try {
    const list = await campusApi.categories()
    categories.value = list
    if (list.length && !list.some((c) => c.id === activeCategory.value)) {
      activeCategory.value = list[0].id
    }
  } catch (err) {
    // 分类失败不阻塞档口加载，档口接口有默认 categoryId=1
    errorMsg.value = errorMessage(err, '分类加载失败')
  }
}

async function loadStalls() {
  loading.value = true
  errorMsg.value = ''
  try {
    const kw = keyword.value.trim()
    stalls.value = kw
      ? await campusApi.searchStalls(kw, 1)
      : await campusApi.stalls(activeCategory.value, 1)
  } catch (err) {
    stalls.value = []
    errorMsg.value = errorMessage(err, '档口加载失败')
  } finally {
    loading.value = false
  }
}

async function selectCategory(id: number) {
  activeCategory.value = id
  keyword.value = ''
  await loadStalls()
}

async function onSearch() {
  await loadStalls()
}

async function onSearchClear() {
  keyword.value = ''
  await loadStalls()
}

async function openStall(stall: Stall) {
  currentStall.value = stall
  showDishes.value = true
  dishes.value = []
  cart.value = {}
  remark.value = ''
  popupError.value = ''
  popupLoading.value = true
  try {
    const page = await campusApi.stallDishes(stall.stallId, 1, 50)
    dishes.value = page.records
    const init: Record<number, number> = {}
    for (const dish of page.records) init[dish.id] = 0
    cart.value = init
  } catch (err) {
    popupError.value = errorMessage(err, '菜品加载失败')
  } finally {
    popupLoading.value = false
  }
}

async function submitOrder() {
  if (!currentStall.value) return
  if (totalCount.value <= 0) {
    showToast('请先选择菜品数量')
    return
  }
  const items = dishes.value
    .filter((d) => (cart.value[d.id] || 0) > 0)
    .map((d) => ({ dishId: d.id, quantity: cart.value[d.id] }))
  submitting.value = true
  try {
    const order = await campusApi.createOrder({
      stallId: currentStall.value.stallId,
      items,
      idempotencyKey: newIdempotencyKey('web-order'),
      remark: remark.value.trim() || undefined,
    })
    showSuccessToast('下单成功')
    showDishes.value = false
    if (order && order.orderId !== undefined) {
      showToast(`订单号 ${order.orderId}`)
    }
    await router.push('/student/orders')
  } catch (err) {
    showFailToast(errorMessage(err, '下单失败'))
  } finally {
    submitting.value = false
  }
}

onMounted(async () => {
  await loadCategories()
  await loadStalls()
})
</script>

<template>
  <div class="student-page">
    <van-search
      v-model="keyword"
      shape="round"
      placeholder="搜索档口名称"
      @search="onSearch"
      @clear="onSearchClear"
    />

    <div class="cat-row">
      <button
        v-for="cat in categories"
        :key="cat.id"
        type="button"
        class="cat-chip"
        :class="{ active: activeCategory === cat.id && !keyword.trim() }"
        @click="selectCategory(cat.id)"
      >
        {{ cat.name }}
      </button>
    </div>

    <div v-if="errorMsg" class="error-box">{{ errorMsg }}</div>

    <div v-if="loading" class="loading-text">正在加载档口…</div>
    <van-empty v-else-if="!stalls.length && !errorMsg" description="暂时没有可点的档口" />

    <div v-for="stall in stalls" :key="stall.stallId" class="card stall-card">
      <div class="stall-title">
        <div>
          <h3>{{ stall.stallName }}</h3>
          <div class="stall-meta">
            <span v-if="stall.categoryName">{{ stall.categoryName }} · </span>
            <span v-if="stall.cafeteria">{{ stall.cafeteria }}</span>
            <span v-if="stall.windowNo"> · {{ stall.windowNo }}</span>
          </div>
        </div>
        <span v-if="stall.score" class="score">★ {{ stall.score }}</span>
      </div>
      <div class="stall-meta extra">
        <span v-if="stall.avgPrice">人均 {{ yuan(stall.avgPrice) }}</span>
        <span v-if="stall.openHours"> · {{ stall.openHours }}</span>
        <span v-if="stall.sold !== undefined"> · 已售 {{ stall.sold }}</span>
      </div>
      <div class="stall-actions">
        <van-button type="primary" size="small" round @click="openStall(stall)">查看菜品 / 点餐</van-button>
      </div>
    </div>

    <van-popup
      v-model:show="showDishes"
      position="bottom"
      round
      closeable
      :style="{ maxHeight: '82vh' }"
    >
      <div class="popup-body">
        <div class="popup-head">
          <h3>{{ currentStall?.stallName || '档口菜品' }}</h3>
          <p class="muted small">
            {{ currentStall?.cafeteria }} {{ currentStall?.windowNo }}
          </p>
        </div>

        <div v-if="popupLoading" class="loading-text">正在加载菜品…</div>
        <div v-else-if="popupError" class="error-box">{{ popupError }}</div>
        <van-empty v-else-if="!dishes.length" description="该档口暂未上架菜品" />

        <div v-else class="dish-list">
          <div v-for="dish in dishes" :key="dish.id" class="dish-row">
            <div class="dish-info">
              <div class="dish-name">{{ dish.name }}</div>
              <div class="dish-desc">{{ dish.description || '暂无描述' }}</div>
              <div class="dish-price-line">
                <span class="price">{{ yuan(dish.price) }}</span>
                <span class="muted small stock-text">库存 {{ dish.stock ?? 0 }}</span>
              </div>
            </div>
            <van-stepper
              v-model="cart[dish.id]"
              :min="0"
              :max="Math.max(0, dish.stock ?? 99)"
              :disabled="(dish.stock ?? 0) <= 0"
              integer
            />
          </div>
        </div>

        <div class="order-bar">
          <van-field
            v-model="remark"
            label="备注"
            placeholder="口味/取餐备注（可选）"
            maxlength="60"
            clearable
          />
          <div class="order-summary">
            <div>
              <span class="muted small">已选 {{ totalCount }} 份，合计 </span>
              <span class="price total-price">{{ yuan(totalFen) }}</span>
            </div>
            <van-button
              type="primary"
              round
              :loading="submitting"
              :disabled="totalCount <= 0"
              @click="submitOrder"
            >
              提交订单
            </van-button>
          </div>
        </div>
      </div>
    </van-popup>
  </div>
</template>

<style scoped>
.cat-row {
  display: flex;
  gap: 8px;
  overflow-x: auto;
  padding: 2px 0 10px;
  -webkit-overflow-scrolling: touch;
}

.cat-chip {
  flex: none;
  border: 1px solid var(--campus-border);
  background: #fff;
  color: #475569;
  padding: 6px 14px;
  border-radius: 999px;
  font-size: 13px;
  cursor: pointer;
}

.cat-chip.active {
  border-color: var(--campus-primary);
  background: #fff7ed;
  color: #c2410c;
  font-weight: 600;
}

.score {
  color: #f59e0b;
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
}

.extra {
  margin-top: 4px;
}

.stall-actions {
  margin-top: 10px;
  display: flex;
  justify-content: flex-end;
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

.small {
  font-size: 12px;
}

.popup-body {
  padding: 16px 14px 20px;
}

.popup-head h3 {
  margin: 0 0 4px;
  font-size: 17px;
  padding-right: 32px;
}

.popup-head p {
  margin: 0 0 8px;
}

.dish-list {
  max-height: 38vh;
  overflow-y: auto;
  padding-right: 2px;
}

.dish-price-line {
  margin-top: 4px;
  display: flex;
  align-items: center;
  gap: 8px;
}

.stock-text {
  color: #94a3b8;
}

.order-bar {
  margin-top: 12px;
  border-top: 1px solid #f1f5f9;
  padding-top: 8px;
}

.order-bar :deep(.van-field) {
  padding-left: 0;
  padding-right: 0;
}

.order-summary {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-top: 8px;
}

.total-price {
  font-size: 18px;
}
</style>
