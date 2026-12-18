import { request } from './http'
import type {
  AdminDishRow,
  AdminMerchantRow,
  CreateOrderPayload,
  Dish,
  Id,
  Meal,
  OrderVO,
  Overview,
  PageResult,
  SeckillPreview,
  ShopType,
  Stall,
  UserInfo,
} from './types'

/** 后端偶尔返回数组或分页对象，这里做容错归一化 */
function toArray<T>(data: T[] | PageResult<T> | null | undefined): T[] {
  if (!data) return []
  if (Array.isArray(data)) return data
  return Array.isArray(data.records) ? data.records : []
}

function toPage<T>(data: PageResult<T> | T[] | null | undefined): PageResult<T> {
  if (!data) {
    return { records: [], total: 0, size: 0, current: 1 }
  }
  if (Array.isArray(data)) {
    return { records: data, total: data.length, size: data.length, current: 1 }
  }
  return {
    records: Array.isArray(data.records) ? data.records : [],
    total: Number(data.total || 0),
    size: Number(data.size || 0),
    current: Number(data.current || 1),
    pages: data.pages,
  }
}

export const authApi = {
  /** 发送验证码（开发环境后端会回显验证码，登录页自动回填） */
  sendCode(phone: string): Promise<string> {
    return request<string>({ method: 'POST', url: '/user/code', params: { phone } })
  },
  login(phone: string, code: string): Promise<string> {
    return request<string>({ method: 'POST', url: '/user/login', data: { phone, code } })
  },
  logout(): Promise<void> {
    return request<void>({ method: 'POST', url: '/user/logout' })
  },
  me(): Promise<UserInfo> {
    return request<UserInfo>({ method: 'GET', url: '/user/me' })
  },
}

export const campusApi = {
  async categories(): Promise<ShopType[]> {
    const data = await request<ShopType[] | PageResult<ShopType>>({ method: 'GET', url: '/campus/categories' })
    return toArray(data)
  },
  async stalls(categoryId: number, current = 1): Promise<Stall[]> {
    const data = await request<Stall[] | PageResult<Stall>>({
      method: 'GET',
      url: '/campus/stalls',
      params: { categoryId, current },
    })
    return toArray(data)
  },
  async searchStalls(keyword: string, current = 1): Promise<Stall[]> {
    const data = await request<Stall[] | PageResult<Stall>>({
      method: 'GET',
      url: '/campus/stalls/search',
      params: { keyword, current },
    })
    return toArray(data)
  },
  async stallDishes(stallId: number, current = 1, size = 50): Promise<PageResult<Dish>> {
    const data = await request<PageResult<Dish> | Dish[]>({
      method: 'GET',
      url: `/campus/stall/${stallId}/dishes`,
      params: { current, size },
    })
    return toPage(data)
  },
  async stallMeals(stallId: number): Promise<Meal[]> {
    const data = await request<Meal[]>({ method: 'GET', url: `/campus/stall/${stallId}/meals` })
    return Array.isArray(data) ? data : []
  },
  createOrder(payload: CreateOrderPayload): Promise<OrderVO> {
    return request<OrderVO>({ method: 'POST', url: '/campus/orders', data: payload })
  },
  async myOrders(params: { current?: number; size?: number; status?: number | '' }): Promise<PageResult<OrderVO>> {
    const data = await request<PageResult<OrderVO>>({
      method: 'GET',
      url: '/campus/orders/my',
      params: {
        current: params.current ?? 1,
        size: params.size ?? 20,
        ...(params.status === '' || params.status === undefined ? {} : { status: params.status }),
      },
    })
    return toPage(data)
  },
  cancelOrder(orderId: Id): Promise<OrderVO> {
    return request<OrderVO>({ method: 'POST', url: `/campus/orders/${orderId}/cancel` })
  },
  seckillPreview(mealId: number): Promise<SeckillPreview> {
    return request<SeckillPreview>({
      method: 'GET',
      url: '/api/agent/tools/seckill/preview',
      params: { mealId },
    })
  },
  seckill(mealId: number): Promise<Id> {
    return request<Id>({ method: 'POST', url: `/voucher-order/seckill/${mealId}` })
  },
}

export const merchantApi = {
  async dishes(params: { current?: number; size?: number }): Promise<PageResult<Dish>> {
    const data = await request<PageResult<Dish> | Dish[]>({
      method: 'GET',
      url: '/merchant/dishes',
      params: { current: params.current ?? 1, size: params.size ?? 10 },
    })
    return toPage(data)
  },
  createDish(dish: Partial<Dish>): Promise<number> {
    return request<number>({ method: 'POST', url: '/merchant/dishes', data: dish })
  },
  updateDish(id: number, dish: Partial<Dish>): Promise<void> {
    return request<void>({ method: 'PUT', url: `/merchant/dishes/${id}`, data: dish })
  },
  deleteDish(id: number): Promise<void> {
    return request<void>({ method: 'DELETE', url: `/merchant/dishes/${id}` })
  },
  async orders(params: {
    current?: number
    size?: number
    status?: number | ''
  }): Promise<PageResult<OrderVO>> {
    const data = await request<PageResult<OrderVO> | OrderVO[]>({
      method: 'GET',
      url: '/merchant/orders',
      params: {
        current: params.current ?? 1,
        size: params.size ?? 10,
        ...(params.status === '' || params.status === undefined ? {} : { status: params.status }),
      },
    })
    return toPage(data)
  },
  acceptOrder(orderId: Id): Promise<OrderVO> {
    return request<OrderVO>({ method: 'POST', url: `/merchant/orders/${orderId}/accept` })
  },
  rejectOrder(orderId: Id, reason?: string): Promise<OrderVO> {
    return request<OrderVO>({
      method: 'POST',
      url: `/merchant/orders/${orderId}/reject`,
      data: { reason: reason || '商家拒单' },
    })
  },
  completeOrder(orderId: Id): Promise<OrderVO> {
    return request<OrderVO>({ method: 'POST', url: `/merchant/orders/${orderId}/complete` })
  },
}

export const adminApi = {
  overview(refresh = false): Promise<Overview> {
    return request<Overview>({
      method: 'GET',
      url: '/admin/overview',
      params: refresh ? { refresh: true } : {},
    })
  },
  async merchants(): Promise<AdminMerchantRow[]> {
    const data = await request<AdminMerchantRow[] | PageResult<AdminMerchantRow>>({
      method: 'GET',
      url: '/admin/merchants',
    })
    return toArray(data)
  },
  bindMerchant(phone: string, shopId: number): Promise<void> {
    return request<void>({ method: 'POST', url: '/admin/merchants/bind', data: { phone, shopId } })
  },
  unbindMerchant(userId: number): Promise<void> {
    return request<void>({ method: 'POST', url: `/admin/merchants/${userId}/unbind` })
  },
  async dishes(): Promise<AdminDishRow[]> {
    const data = await request<AdminDishRow[] | PageResult<AdminDishRow>>({
      method: 'GET',
      url: '/admin/dishes',
    })
    return toArray(data)
  },
  async categories(): Promise<ShopType[]> {
    const data = await request<ShopType[] | PageResult<ShopType>>({
      method: 'GET',
      url: '/admin/categories',
    })
    return toArray(data)
  },
  async orders(params: { current?: number; size?: number; status?: number | '' }): Promise<PageResult<OrderVO>> {
    const data = await request<PageResult<OrderVO> | OrderVO[]>({
      method: 'GET',
      url: '/admin/orders',
      params: {
        current: params.current ?? 1,
        size: params.size ?? 10,
        ...(params.status === '' || params.status === undefined ? {} : { status: params.status }),
      },
    })
    return toPage(data)
  },
}
