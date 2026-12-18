/** 金额：分 → ¥0.00 */
export function yuan(fen?: number | null): string {
  if (fen === null || fen === undefined || Number.isNaN(Number(fen))) return '—'
  return '¥' + (Number(fen) / 100).toFixed(2)
}

/** 金额：分 → 输入框用数字字符串（如 12.50） */
export function fenToInput(fen?: number | null): string {
  if (fen === null || fen === undefined) return ''
  return (Number(fen) / 100).toFixed(2)
}

/** 金额：元 → 分 */
export function yuanToFen(value: string | number): number {
  const n = Number(value)
  if (!Number.isFinite(n)) return NaN
  return Math.round(n * 100)
}

export const ORDER_STATUS_TEXT: Record<number, string> = {
  0: '处理中',
  10: '待接单',
  20: '备餐中',
  30: '已完成',
  40: '已取消',
}

export function orderStatusText(status?: number | null): string {
  if (status === null || status === undefined) return '—'
  return ORDER_STATUS_TEXT[status] || `状态 ${status}`
}

export function orderStatusClass(status?: number | null): string {
  switch (status) {
    case 10:
      return 'status-waiting'
    case 20:
      return 'status-preparing'
    case 30:
      return 'status-completed'
    case 40:
      return 'status-cancelled'
    default:
      return 'status-other'
  }
}

/** Element Plus el-tag 的 type */
export function orderTagType(status?: number | null): 'warning' | 'primary' | 'success' | 'info' | 'danger' {
  switch (status) {
    case 10:
      return 'warning'
    case 20:
      return 'primary'
    case 30:
      return 'success'
    case 40:
      return 'info'
    default:
      return 'info'
  }
}

export function channelText(channel?: number | null): string {
  if (channel === 2) return '秒杀'
  if (channel === 1) return '普通'
  return '—'
}

/** 时间展示：把 LocalDateTime 的 T 替换为空格，并去掉毫秒/时区尾巴 */
export function formatTime(value?: string | null): string {
  if (!value) return '—'
  return String(value).replace('T', ' ').replace(/\.\d+$/, '').replace(/Z$/, '')
}

/** 生成下单幂等键：同一用户重复提交同一次请求会命中后端唯一索引幂等 */
export function newIdempotencyKey(prefix = 'web'): string {
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`
}

export function itemsSummary(order: { items?: Array<{ dishName?: string; quantity?: number }> }): string {
  const items = order.items || []
  if (!items.length) return '—'
  return items.map((it) => `${it.dishName || '菜品'} ×${it.quantity ?? 1}`).join('，')
}
