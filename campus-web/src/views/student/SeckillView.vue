<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showFailToast, showSuccessToast, showToast } from 'vant'
import { campusApi } from '@/api'
import { errorMessage } from '@/api/http'
import type { SeckillPreview } from '@/api/types'

const router = useRouter()

const mealId = ref('1')
const preview = ref<SeckillPreview | null>(null)
const loading = ref(false)
const submitting = ref(false)
const errorMsg = ref('')
const lastOrderId = ref('')

const QUICK_IDS = [1, 3, 11]

function pickMealId(id: number) {
  mealId.value = String(id)
  void loadPreview()
}

function parseMealId(): number | null {
  const n = Number(mealId.value.trim())
  if (!Number.isInteger(n) || n <= 0) {
    errorMsg.value = '请输入有效的秒杀活动 ID（正整数）'
    return null
  }
  return n
}

async function loadPreview(autoTip = false) {
  errorMsg.value = ''
  const id = parseMealId()
  if (id === null) return
  loading.value = true
  try {
    preview.value = await campusApi.seckillPreview(id)
    if (autoTip) showToast('资格已刷新')
  } catch (err) {
    preview.value = null
    errorMsg.value = errorMessage(err, '秒杀资格查询失败')
  } finally {
    loading.value = false
  }
}

async function doSeckill() {
  errorMsg.value = ''
  const id = parseMealId()
  if (id === null) return
  submitting.value = true
  try {
    const orderId = await campusApi.seckill(id)
    lastOrderId.value = String(orderId ?? '')
    showSuccessToast('秒杀资格通过，订单已受理')
    await loadPreview()
  } catch (err) {
    const msg = errorMessage(err, '秒杀失败')
    errorMsg.value = msg
    showFailToast(msg)
    // 失败后刷新一次资格（库存/是否已购可能变化）
    try {
      preview.value = await campusApi.seckillPreview(id)
    } catch {
      // 忽略刷新失败，保留错误提示
    }
  } finally {
    submitting.value = false
  }
}

onMounted(() => {
  void loadPreview()
})
</script>

<template>
  <div class="student-page">
    <div class="card seckill-hero">
      <div class="hero-title">⚡ 限时秒杀</div>
      <div class="hero-sub">Redis Lua 原子预检 → RabbitMQ → 订单/库存最终一致；一秒最多 5 次请求</div>
    </div>

    <div class="card">
      <h3>选择秒杀活动</h3>
      <div class="quick-row">
        <button
          v-for="id in QUICK_IDS"
          :key="id"
          type="button"
          class="quick-chip"
          :class="{ active: Number(mealId) === id }"
          @click="pickMealId(id)"
        >
          种子活动 {{ id }}
        </button>
      </div>
      <van-field
        v-model="mealId"
        type="digit"
        label="活动 ID"
        placeholder="请输入秒杀套餐 ID"
        clearable
        @keyup.enter="loadPreview()"
      />
      <div class="btn-row">
        <van-button plain round :loading="loading" @click="loadPreview()">查询资格</van-button>
        <van-button
          type="primary"
          round
          :loading="submitting"
          :disabled="loading"
          @click="doSeckill"
        >
          立即秒杀
        </van-button>
      </div>
    </div>

    <div v-if="errorMsg" class="error-box">{{ errorMsg }}</div>

    <div v-if="lastOrderId" class="card success-card">
      <div class="success-title">最近一次秒杀已受理</div>
      <div class="order-id">订单号：{{ lastOrderId }}</div>
      <div class="muted small">订单由 MQ 异步落库，稍后可在“我的订单”查看进度</div>
      <div class="success-actions">
        <van-button size="small" type="primary" plain round @click="router.push('/student/orders')">
          查看我的订单
        </van-button>
      </div>
    </div>

    <div v-if="preview" class="card">
      <div class="preview-head">
        <h3>活动 #{{ preview.mealId }} 当前状态</h3>
        <span class="status-tag" :class="preview.canSeckill ? 'status-completed' : 'status-cancelled'">
          {{ preview.canSeckill ? '可抢购' : preview.alreadyBought ? '已抢到' : '不可抢' }}
        </span>
      </div>
      <div class="preview-grid">
        <div class="preview-item">
          <div class="num">{{ preview.stock ?? '—' }}</div>
          <div class="lbl">Redis 剩余库存</div>
        </div>
        <div class="preview-item">
          <div class="num">{{ preview.started ? '已开始' : '未开始' }}</div>
          <div class="lbl">开始状态</div>
        </div>
        <div class="preview-item">
          <div class="num">{{ preview.ended ? '已结束' : '进行中' }}</div>
          <div class="lbl">结束状态</div>
        </div>
        <div class="preview-item">
          <div class="num">{{ preview.alreadyBought ? '是' : '否' }}</div>
          <div class="lbl">当前用户已下单</div>
        </div>
      </div>
      <p class="muted small tip-line">
        预检通过不代表一定落单：最终由 Lua 原子校验与 MQ 投递结果决定；失败会自动补偿 Redis 库存。
      </p>
    </div>

    <div v-if="!preview && !loading && !errorMsg" class="card muted small">
      输入活动 ID 或点击上方种子活动查询当前秒杀资格
    </div>
  </div>
</template>

<style scoped>
.seckill-hero {
  background: linear-gradient(135deg, #7c2d12, #ea580c);
  color: #fff;
}

.hero-title {
  font-size: 20px;
  font-weight: 700;
  margin-bottom: 6px;
}

.hero-sub {
  font-size: 12px;
  color: #ffedd5;
  line-height: 1.6;
}

.quick-row {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 8px;
}

.quick-chip {
  border: 1px solid var(--campus-border);
  background: #f8fafc;
  color: #475569;
  border-radius: 999px;
  padding: 5px 12px;
  font-size: 12px;
  cursor: pointer;
}

.quick-chip.active {
  border-color: var(--campus-primary);
  background: #fff7ed;
  color: #c2410c;
  font-weight: 600;
}

.btn-row {
  display: flex;
  gap: 10px;
  margin-top: 12px;
}

.btn-row :deep(.van-button) {
  flex: 1;
}

.error-box {
  margin-bottom: 12px;
  padding: 10px 12px;
  border-radius: 8px;
  background: #fef2f2;
  color: #b91c1c;
  font-size: 13px;
}

.success-card {
  border: 1px solid #bbf7d0;
  background: #f0fdf4;
}

.success-title {
  font-weight: 600;
  color: #15803d;
  margin-bottom: 6px;
}

.order-id {
  font-size: 13px;
  word-break: break-all;
  margin-bottom: 4px;
}

.success-actions {
  margin-top: 10px;
}

.preview-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.preview-head h3 {
  margin: 0;
}

.preview-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
  margin-top: 12px;
}

.preview-item {
  background: #f8fafc;
  border-radius: 10px;
  padding: 10px;
  text-align: center;
}

.preview-item .num {
  font-size: 16px;
  font-weight: 700;
  color: var(--campus-text);
}

.preview-item .lbl {
  margin-top: 4px;
  font-size: 11px;
  color: var(--campus-muted);
}

.tip-line {
  margin: 10px 0 0;
  line-height: 1.6;
}

.small {
  font-size: 12px;
}
</style>
