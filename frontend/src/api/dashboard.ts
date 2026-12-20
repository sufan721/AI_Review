// 统一的 HTTP 请求封装（自动带鉴权、错误处理）
import { request } from './request'
// 大屏相关数据类型
import type {
  DashboardOverview,   // 顶部汇总
  DashboardTrend,      // 趋势
  DashboardUserDetail, // 用户详情
  DashboardUserRow,    // 用户排行行
  TrendGranularity,    // 时间粒度
  UserSort,            // 排序字段
} from '../types/dashboard'

/** 数字大屏数据接口（后端仅 ROLE_ADMIN 可访问）。 */
export const dashboardApi = {
  // 顶部汇总卡片
  overview: () => request<DashboardOverview>('/api/admin/dashboard/overview'),

  // 用户列表：支持关键字、排序字段、排序方向
  users: (params: { keyword?: string; sort?: UserSort; order?: 'asc' | 'desc' } = {}) => {
    const query = new URLSearchParams()
    // 关键字非空才拼进查询串
    if (params.keyword !== undefined && params.keyword !== '') query.set('keyword', params.keyword)
    if (params.sort !== undefined) query.set('sort', params.sort)
    if (params.order !== undefined) query.set('order', params.order)
    // 有参数才加 ?，否则直接请求列表
    const suffix = query.toString() === '' ? '' : `?${query.toString()}`
    return request<DashboardUserRow[]>(`/api/admin/dashboard/users${suffix}`)
  },

  // 趋势：必填粒度，可选范围与用户
  trend: (params: {
    granularity: TrendGranularity
    range?: number
    userId?: number | null
  }) => {
    const query = new URLSearchParams({ granularity: params.granularity })
    if (params.range !== undefined) query.set('range', String(params.range))
    // userId 非空才拼（空表示全站）
    if (params.userId !== undefined && params.userId !== null) query.set('userId', String(params.userId))
    return request<DashboardTrend>(`/api/admin/dashboard/trend?${query.toString()}`)
  },

  // 单用户详情
  userDetail: (userId: number) => request<DashboardUserDetail>(`/api/admin/dashboard/users/${userId}`),
}

/**
 * 个人大屏：任意登录用户可用，数据范围恒为本人（后端不接受 userId 参数）。
 */
export const myDashboardApi = {
  // 我的汇总
  overview: () => request<DashboardOverview>('/api/dashboard/overview'),
  // 我的趋势：只传粒度与可选范围
  trend: (params: { granularity: TrendGranularity; range?: number }) => {
    const query = new URLSearchParams({ granularity: params.granularity })
    if (params.range !== undefined) query.set('range', String(params.range))
    return request<DashboardTrend>(`/api/dashboard/trend?${query.toString()}`)
  },
  // 我的详情
  detail: () => request<DashboardUserDetail>('/api/dashboard/detail'),
}
