<script setup lang="ts">
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { authApi } from '@/api'
import { errorMessage } from '@/api/http'
import { homePath, useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const phone = ref('')
const code = ref('')
const sending = ref(false)
const logging = ref(false)
const errorMsg = ref('')
const hintMsg = ref('')

const DEMO_ACCOUNTS = [
  { label: '学生', phone: '13800138002' },
  { label: '商家 A', phone: '13900000001' },
  { label: '商家 B', phone: '13900000002' },
  { label: '管理员', phone: '13900000000' },
]

function pickAccount(phoneValue: string) {
  phone.value = phoneValue
  code.value = ''
  errorMsg.value = ''
  hintMsg.value = ''
}

function validatePhone(): boolean {
  if (!/^1\d{10}$/.test(phone.value.trim())) {
    errorMsg.value = '请输入 11 位手机号'
    return false
  }
  return true
}

async function onSendCode() {
  errorMsg.value = ''
  hintMsg.value = ''
  if (!validatePhone()) return
  sending.value = true
  try {
    const data = await authApi.sendCode(phone.value.trim())
    if (data && /^\d{6}$/.test(String(data))) {
      // 开发环境后端回显验证码（CAMPUS_DEV_RETURN_CODE=true），直接帮用户填上方便演示
      code.value = String(data)
      hintMsg.value = '验证码已发送，开发环境已自动回填'
    } else {
      hintMsg.value = '验证码已发送，请查看短信或后端日志填写'
    }
  } catch (err) {
    errorMsg.value = errorMessage(err, '验证码发送失败')
  } finally {
    sending.value = false
  }
}

async function onLogin() {
  errorMsg.value = ''
  if (!validatePhone()) return
  if (!/^\d{6}$/.test(code.value.trim())) {
    errorMsg.value = '请输入 6 位验证码'
    return
  }
  logging.value = true
  try {
    const me = await auth.login(phone.value.trim(), code.value.trim())
    const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : ''
    const rolePrefix = me.role === 0 ? '/student' : me.role === 1 ? '/merchant' : '/admin'
    const target = redirect.startsWith(rolePrefix) ? redirect : homePath(me.role)
    await router.replace(target)
  } catch (err) {
    errorMsg.value = errorMessage(err, '登录失败')
  } finally {
    logging.value = false
  }
}
</script>

<template>
  <div class="login-page">
    <div class="login-card">
      <div class="brand-side">
        <div class="eyebrow">CAMPUS BITE · D5</div>
        <h1>校园食刻</h1>
        <p class="slogan">分布式校园点餐平台</p>
        <ul class="highlights">
          <li>学生 H5：档口点餐、限时秒杀、我的订单</li>
          <li>商家工作台：菜品管理、接单/拒单/完成</li>
          <li>管理后台：聚合看板、商家绑定、审计查询</li>
        </ul>
        <p class="brand-tip">统一网关鉴权 · 全链 RequestId · BFF 降级看板</p>
      </div>

      <div class="form-side">
        <h2>验证码登录</h2>
        <p class="sub">所有角色共用同一个登录入口，登录后自动进入对应端</p>

        <label class="field-label" for="phone">手机号</label>
        <input
          id="phone"
          v-model="phone"
          class="field-input"
          type="tel"
          maxlength="11"
          autocomplete="tel"
          placeholder="请输入 11 位手机号"
          @keyup.enter="onLogin"
        />

        <label class="field-label" for="code">验证码</label>
        <div class="code-row">
          <input
            id="code"
            v-model="code"
            class="field-input"
            type="text"
            inputmode="numeric"
            maxlength="6"
            placeholder="6 位验证码"
            @keyup.enter="onLogin"
          />
          <button class="ghost-btn" type="button" :disabled="sending" @click="onSendCode">
            {{ sending ? '发送中…' : '获取验证码' }}
          </button>
        </div>

        <p v-if="hintMsg" class="hint">{{ hintMsg }}</p>
        <p v-if="errorMsg" class="error">{{ errorMsg }}</p>

        <button class="primary-btn" type="button" :disabled="logging" @click="onLogin">
          {{ logging ? '登录中…' : '登录' }}
        </button>

        <div class="demo-box">
          <div class="demo-title">演示账号（点击快速填入）</div>
          <div class="demo-list">
            <button
              v-for="acc in DEMO_ACCOUNTS"
              :key="acc.phone"
              type="button"
              class="demo-chip"
              :class="{ active: phone === acc.phone }"
              @click="pickAccount(acc.phone)"
            >
              {{ acc.label }} <span>{{ acc.phone }}</span>
            </button>
          </div>
          <p class="demo-tip">开发环境验证码由后端回显自动回填；生产环境关闭回显后需接短信网关。</p>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.login-page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px 16px;
  background:
    radial-gradient(circle at 12% 12%, rgba(249, 115, 22, 0.22), transparent 36%),
    radial-gradient(circle at 88% 84%, rgba(234, 88, 12, 0.18), transparent 34%),
    #f5f6fa;
}

.login-card {
  width: 100%;
  max-width: 900px;
  display: grid;
  grid-template-columns: 1.05fr 1fr;
  background: #fff;
  border-radius: 20px;
  overflow: hidden;
  box-shadow: 0 24px 60px rgba(15, 23, 42, 0.14);
}

.brand-side {
  padding: 44px 36px;
  color: #fff;
  background: linear-gradient(150deg, #111827 0%, #1f2937 58%, #7c2d12 100%);
  display: flex;
  flex-direction: column;
  justify-content: center;
}

.eyebrow {
  font-size: 12px;
  letter-spacing: 2px;
  color: #fb923c;
  font-weight: 600;
}

.brand-side h1 {
  margin: 12px 0 6px;
  font-size: 34px;
  letter-spacing: 2px;
}

.slogan {
  margin: 0 0 22px;
  color: #d1d5db;
  font-size: 15px;
}

.highlights {
  margin: 0;
  padding-left: 18px;
  line-height: 2;
  color: #e5e7eb;
  font-size: 14px;
}

.brand-tip {
  margin-top: 26px;
  font-size: 12px;
  color: #9ca3af;
}

.form-side {
  padding: 40px 36px;
  display: flex;
  flex-direction: column;
  justify-content: center;
}

.form-side h2 {
  margin: 0;
  font-size: 24px;
}

.sub {
  margin: 8px 0 24px;
  color: var(--campus-muted);
  font-size: 13px;
}

.field-label {
  font-size: 13px;
  font-weight: 600;
  margin: 12px 0 6px;
  color: #374151;
}

.field-input {
  width: 100%;
  height: 42px;
  padding: 0 12px;
  border: 1px solid #d1d5db;
  border-radius: 10px;
  font-size: 15px;
  outline: none;
  background: #fff;
  color: var(--campus-text);
}

.field-input:focus {
  border-color: var(--campus-primary);
  box-shadow: 0 0 0 3px rgba(249, 115, 22, 0.14);
}

.code-row {
  display: flex;
  gap: 10px;
}

.code-row .field-input {
  flex: 1;
}

.ghost-btn {
  white-space: nowrap;
  height: 42px;
  padding: 0 14px;
  border-radius: 10px;
  border: 1px solid #f97316;
  background: #fff7ed;
  color: #c2410c;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}

.ghost-btn:disabled,
.primary-btn:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.primary-btn {
  margin-top: 20px;
  height: 44px;
  border: none;
  border-radius: 10px;
  background: linear-gradient(135deg, #f97316, #ea580c);
  color: #fff;
  font-size: 16px;
  font-weight: 600;
  cursor: pointer;
  box-shadow: 0 8px 18px rgba(249, 115, 22, 0.28);
}

.hint {
  margin: 10px 0 0;
  color: #15803d;
  font-size: 12px;
}

.error {
  margin: 10px 0 0;
  color: #dc2626;
  font-size: 13px;
}

.demo-box {
  margin-top: 22px;
  padding-top: 16px;
  border-top: 1px dashed var(--campus-border);
}

.demo-title {
  font-size: 12px;
  color: var(--campus-muted);
  margin-bottom: 8px;
}

.demo-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.demo-chip {
  border: 1px solid var(--campus-border);
  background: #f8fafc;
  border-radius: 999px;
  padding: 6px 10px;
  font-size: 12px;
  cursor: pointer;
  color: #334155;
}

.demo-chip span {
  color: #64748b;
  margin-left: 4px;
}

.demo-chip.active {
  border-color: var(--campus-primary);
  background: #fff7ed;
  color: #c2410c;
}

.demo-tip {
  margin: 10px 0 0;
  font-size: 11px;
  color: #94a3b8;
  line-height: 1.6;
}

@media (max-width: 760px) {
  .login-card {
    grid-template-columns: 1fr;
    max-width: 420px;
  }

  .brand-side {
    display: none;
  }

  .form-side {
    padding: 28px 22px;
  }
}
</style>
