// 统一请求封装：del/patch/post/put/request/getToken
import { del, getToken, patch, post, put, request } from './request'
// 运行日志查询串构造工具
import { buildLogQuery } from '../utils/logs'
// 运行日志查询参数类型
import type { LogQueryParams } from '../utils/logs'
// 分页结果类型
import type { PageResult } from '../types/api'
// 管理后台各类型（含日志相关类型）
import type {
  AdminUser,               // 管理后台用户视图
  BootstrapStatus,         // 实例初始化状态
  GeneralSetting,          // 实例访问与策略开关
  IdentityProvider,        // 身份提供方
  IdentityProviderPayload, // 身份提供方载荷
  InstanceSetting,         // 实例设置项
  InstanceSettingPayload,  // 实例设置项载荷
  LogPage,                 // 运行日志分页结果
  LoginLogFilters,         // 登录日志筛选条件
  LoginLogItem,            // 登录日志条目
  ModelConfig,             // 模型配置
  ModelTestResult,         // 模型测试结果
  OperationLogFilters,     // 操作日志筛选条件
  OperationLogItem,        // 操作日志条目
  SttModel,                // STT 语音识别模型
  TtsModel,                // TTS 语音合成模型
} from '../types/admin'

// 路径段 URL 编码（身份提供方 uid、设置项 name 等）
function segment(value: string): string {
  return encodeURIComponent(value)
}

// 身份提供方接口集合
export const identityProviderApi = {
  list: () => request<IdentityProvider[]>('/api/identity-providers'),
  detail: (uid: string) => request<IdentityProvider>(`/api/identity-providers/${segment(uid)}`),
  create: (payload: IdentityProviderPayload) => post<IdentityProvider>('/api/identity-providers', payload),
  update: (uid: string, payload: IdentityProviderPayload) =>
    patch<IdentityProvider>(`/api/identity-providers/${segment(uid)}`, payload),
  remove: (uid: string) => del<null>(`/api/identity-providers/${segment(uid)}`),
}

// 实例设置接口集合
export const instanceSettingApi = {
  list: () => request<InstanceSetting[]>('/api/instance/settings'),
  get: (name: string) => request<InstanceSetting>(`/api/instance/settings/${segment(name)}`),
  upsert: (name: string, payload: InstanceSettingPayload) =>
    put<InstanceSetting>(`/api/instance/settings/${segment(name)}`, payload),
  general: () => request<GeneralSetting>('/api/instance/settings/general'),
  updateGeneral: (payload: GeneralSetting) =>
    put<GeneralSetting>('/api/instance/settings/general', payload),
  model: () => request<ModelConfig>('/api/instance/settings/model'),
  updateModel: (payload: ModelConfig) =>
    put<ModelConfig>('/api/instance/settings/model', payload),
  testModel: (kind: 'EMBEDDING' | 'TEXT') =>
    post<ModelTestResult>('/api/instance/settings/model/test', { kind }),
  /** TTS 试听：按提交的（可未保存）配置合成固定文本，返回音频 Blob。 */
  testTts: async (model: TtsModel): Promise<Blob> => {
    // 取当前令牌用于鉴权
    const token = getToken()
    // 用原生 fetch 拉取音频 Blob（需携带 Authorization）
    const response = await fetch('/api/instance/settings/tts/test', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        // 有令牌才带 Authorization
        ...(token === null ? {} : { Authorization: `Bearer ${token}` }),
      },
      body: JSON.stringify(model),
    })
    // 非 2xx 抛错
    if (!response.ok) {
      const text = await response.text()
      try {
        // 解析后端错误消息
        const body = JSON.parse(text) as { message?: string }
        throw new Error(body.message ?? 'TTS 模型测试失败')
      } catch (caught) {
        // 非 JSON 响应按通用错误；否则原样抛出
        if (caught instanceof SyntaxError) throw new Error('TTS 模型测试失败')
        throw caught
      }
    }
    // 校验响应是音频类型
    const contentType = response.headers.get('Content-Type') ?? ''
    if (!contentType.toLowerCase().startsWith('audio/')) {
      throw new Error('TTS 模型返回了非音频内容')
    }
    return response.blob()
  },
  ttsModels: () => request<TtsModel[]>('/api/instance/settings/tts-models'),
  updateTtsModels: (payload: TtsModel[]) =>
    put<TtsModel[]>('/api/instance/settings/tts-models', payload),
  sttModels: () => request<SttModel[]>('/api/instance/settings/stt-models'),
  updateSttModels: (payload: SttModel[]) =>
    put<SttModel[]>('/api/instance/settings/stt-models', payload),
}

/** 实例级匿名状态（首次注册引导）。 */
export const instanceApi = {
  bootstrap: () => request<BootstrapStatus>('/api/instance/bootstrap'),
}

// 管理后台接口集合（用户管理 + 日志中心）
export const adminApi = {
  // —— 用户管理 ——
  users: () => request<AdminUser[]>('/api/admin/users'),
  createUser: (payload: { username: string; password: string }) =>
    post<AdminUser>('/api/admin/users', payload),
  grantAdmin: (id: number) => post<null>(`/api/admin/users/${id}/roles/admin`),
  revokeAdmin: (id: number) => del<null>(`/api/admin/users/${id}/roles/admin`),
  updateStatus: (id: number, status: number) =>
    put<null>(`/api/admin/users/${id}/status?status=${status}`),
  deleteUser: (id: number) => del<null>(`/api/admin/users/${id}`),
  changePassword: (id: number, newPassword: string) =>
    put<null>(`/api/admin/users/${id}/password`, { newPassword }),
  changeUsername: (id: number, newUsername: string) =>
    put<null>(`/api/admin/users/${id}/username`, { newUsername }),
  // —— 日志中心 ——
  /** 运行日志查询：支持分页、级别、关键字与 traceId 筛选。 */
  logs: (params: LogQueryParams = {}) =>
    request<LogPage>(`/api/admin/logs${buildLogQuery(params)}`),
  /** 登录日志查询：用户名、登录方式、成功与否。 */
  loginLogs: (params: { page?: number; size?: number } & Partial<LoginLogFilters> = {}) =>
    request<PageResult<LoginLogItem>>(`/api/admin/logs/logins${buildDbLogQuery(params)}`),
  /** 操作日志查询：模块、操作人、成功与否、关键字。 */
  operationLogs: (params: { page?: number; size?: number } & Partial<OperationLogFilters> = {}) =>
    request<PageResult<OperationLogItem>>(`/api/admin/logs/operations${buildDbLogQuery(params)}`),
}

/** 登录日志 / 操作日志的查询串：空值不传，布尔值转成 true/false。 */
function buildDbLogQuery(params: Record<string, string | number | boolean | undefined>): string {
  const query = new URLSearchParams()
  // 遍历所有参数
  for (const [key, value] of Object.entries(params)) {
    // 空值（undefined / 空串）跳过
    if (value === undefined || value === '') continue
    query.set(key, String(value))
  }
  const qs = query.toString()
  return qs === '' ? '' : `?${qs}`
}
