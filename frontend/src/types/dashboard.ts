/** 数字大屏数据类型，与后端 DashboardVO 一一对应。 */

// 顶部汇总卡片
export interface DashboardOverview {
  userCount: number        // 用户总数（个人视角恒为 1）
  tokenUsed: number        // 已用 Token
  tokenQuota: number       // Token 总额度
  tokenRemaining: number   // 剩余 Token
  storageUsed: number      // 已用存储字节
  storageQuota: number     // 存储总额度字节
  storageRemaining: number // 剩余存储字节
  todayTokens: number      // 今日 Token
  todayCalls: number       // 今日调用次数
  activeUsers: number      // 活跃用户数
  totalCalls: number       // 累计调用次数
  updatedAt: string        // 数据生成时间
}

// 用户排行里的一行
export interface DashboardUserRow {
  userId: number             // 用户 id
  username: string           // 登录名
  nickname: string | null    // 昵称（可能为空）
  tokenUsed: number          // 已用 Token
  tokenQuota: number         // Token 额度
  tokenRemaining: number     // 剩余 Token
  tokenPercent: number       // Token 使用百分比
  storageUsed: number        // 已用存储
  storageQuota: number       // 存储额度
  storageRemaining: number   // 剩余存储
  storagePercent: number     // 存储使用百分比
  callCount: number          // 累计调用次数
  lastActiveAt: string | null // 最近活跃时间
}

// 趋势图单个点位
export interface DashboardTrendPoint {
  label: string  // 桶标签（日期/月）
  tokens: number // 该桶 Token
  calls: number  // 该桶调用次数
}

// 时间粒度联合类型
export type TrendGranularity = 'day' | 'week' | 'month'

// 趋势数据
export interface DashboardTrend {
  granularity: TrendGranularity // 粒度
  points: DashboardTrendPoint[] // 点位序列
  totalTokens: number           // 区间累计 Token
  totalCalls: number            // 区间累计调用
}

// 单用户详情
export interface DashboardUserDetail {
  user: DashboardUserRow                                  // 额度行
  scenes: { scene: string; tokens: number; calls: number }[]  // 场景分布
  recent: { scene: string; model: string; tokens: number; createdAt: string }[] // 最近调用
}

// 用户排序字段联合类型
export type UserSort = 'token' | 'storage' | 'calls'
