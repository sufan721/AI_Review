import { del, getToken, patch, post, put, request } from './request'
import { buildLogQuery } from '../utils/logs'
import type { LogQueryParams } from '../utils/logs'
import type {
  AdminUser,
  BootstrapStatus,
  GeneralSetting,
  IdentityProvider,
  IdentityProviderPayload,
  InstanceSetting,
  InstanceSettingPayload,
  LogPage,
  ModelConfig,
  ModelTestResult,
  SttModel,
  TtsModel,
} from '../types/admin'

function segment(value: string): string {
  return encodeURIComponent(value)
}

export const identityProviderApi = {
  list: () => request<IdentityProvider[]>('/api/identity-providers'),
  detail: (uid: string) => request<IdentityProvider>(`/api/identity-providers/${segment(uid)}`),
  create: (payload: IdentityProviderPayload) => post<IdentityProvider>('/api/identity-providers', payload),
  update: (uid: string, payload: IdentityProviderPayload) =>
    patch<IdentityProvider>(`/api/identity-providers/${segment(uid)}`, payload),
  remove: (uid: string) => del<null>(`/api/identity-providers/${segment(uid)}`),
}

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
    const token = getToken()
    const response = await fetch('/api/instance/settings/tts/test', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        ...(token === null ? {} : { Authorization: `Bearer ${token}` }),
      },
      body: JSON.stringify(model),
    })
    if (!response.ok) {
      const text = await response.text()
      try {
        const body = JSON.parse(text) as { message?: string }
        throw new Error(body.message ?? 'TTS 模型测试失败')
      } catch (caught) {
        if (caught instanceof SyntaxError) throw new Error('TTS 模型测试失败')
        throw caught
      }
    }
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

export const adminApi = {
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
  /** 运行日志查询：支持分页、级别、关键字与 traceId 筛选。 */
  logs: (params: LogQueryParams = {}) =>
    request<LogPage>(`/api/admin/logs${buildLogQuery(params)}`),
}
