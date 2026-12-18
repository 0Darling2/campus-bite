/** 大整数 ID（雪花订单号由 json-bigint 转成字符串，小 ID 保持 number） */
export type Id = string | number

/** 后端统一响应包络（campus-common Result<T>） */
export interface Result<T> {
  success: boolean
  errorMsg?: string | null
  data: T
  total?: number | null
}

/** MyBatis-Plus 分页结构 */
export interface PageResult<T> {
  records: T[]
  total: number
  size: number
  current: number
  pages?: number
}

/** /user/me 返回的当前登录用户（身份来自网关鉴权快照） */
export interface UserInfo {
  id: number
  nickName?: string
  icon?: string
  /** 0 学生 / 1 商家 / 2 管理员 */
  role: number
  shopId?: number | null
}

export interface ShopType {
  id: number
  name: string
  icon?: string
  sort?: number
}

/** /campus/stalls 返回的档口视图对象（CampusStallVO） */
export interface Stall {
  stallId: number
  stallName: string
  categoryId?: number
  categoryName?: string
  images?: string[]
  /** 所在食堂 */
  cafeteria?: string
  /** 窗口位置 */
  windowNo?: string
  avgPrice?: number
  sold?: number
  commentCount?: number
  score?: number
  openHours?: string
  distance?: number
}

/** 菜品实体（/campus/stall/{id}/dishes、/merchant/dishes、/admin/dishes） */
export interface Dish {
  id: number
  shopId?: number
  name: string
  /** 单位：分 */
  price: number
  categoryId?: number
  spicyLevel?: number
  isHalal?: number
  description?: string
  /** 1 在售 0 下架 */
  status: number
  stock?: number
  createTime?: string
  updateTime?: string
  [key: string]: any
}

/** 学生侧菜品详情（/campus/dish/{id}） */
export interface DishDetail {
  dishId: number
  stallId: number
  name: string
  price: number
  categoryId?: number
  spicyLevel?: number
  isHalal?: number
  allergens?: string[]
  ingredients?: string
  mealPeriod?: string[]
  description?: string
  stock?: number
  status?: number
}

/** 档口套餐（含秒杀套餐，/campus/stall/{id}/meals） */
export interface Meal {
  mealId: number
  stallId: number
  mealName: string
  subtitle?: string
  rules?: string
  /** 支付金额（分） */
  payValue?: number
  actualValue?: number
  /** 0 普通套餐 1 秒杀套餐 */
  type: number
  stock?: number
  beginTime?: string
  endTime?: string
}

export interface OrderItemVO {
  dishId?: number
  voucherId?: number
  dishName?: string
  price?: number
  quantity?: number
  subtotal?: number
}

/** 订单视图对象（OrderVO） */
export interface OrderVO {
  orderId: Id
  shopId: number
  /** 1 普通点餐 / 2 秒杀 */
  channel: number
  /** 10 待接单 / 20 备餐中 / 30 已完成 / 40 已取消 */
  status: number
  /** 订单总额（分） */
  amount: number
  remark?: string
  cancelReason?: string
  items?: OrderItemVO[]
  createTime?: string
  [key: string]: any
}

/** 秒杀只读预览（/api/agent/tools/seckill/preview） */
export interface SeckillPreview {
  mealId: number
  stock?: number
  started: boolean
  ended: boolean
  alreadyBought: boolean
  canSeckill: boolean
}

/** 管理员视角的商家绑定行（/admin/merchants 返回下划线字段） */
export interface AdminMerchantRow {
  id: number
  phone?: string
  nick_name?: string
  shop_id?: number | null
  stall_name?: string | null
}

/** 管理员视角的全平台菜品行（/admin/dishes） */
export interface AdminDishRow {
  id: number
  shop_id: number
  stall_name?: string
  name: string
  price: number
  status: number
}

/** 管理端看板（/admin/overview）；降级时缺失域字段为 undefined，前端不伪造 0 */
export interface Overview {
  students?: number
  merchants?: number
  admins?: number
  totalUsers?: number
  stalls?: number
  dishes?: number
  onSaleDishes?: number
  vouchers?: number
  seckillVouchers?: number
  orders?: number
  normalOrders?: number
  seckillOrders?: number
  creating?: number
  waitingAccept?: number
  preparing?: number
  completed?: number
  cancelled?: number
  /** 已完成订单金额（分） */
  completedAmount?: number
  degraded?: boolean
  unavailable?: string[]
  errors?: Record<string, string>
  cache?: string
  generatedAt?: string
  [key: string]: any
}

export interface CreateOrderPayload {
  stallId: number
  items: Array<{ dishId: number; quantity: number }>
  idempotencyKey: string
  remark?: string
}
