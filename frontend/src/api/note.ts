// 引入通用请求方法（get/post/put/patch/delete 封装）
import { del, patch, post, put, request } from './request'
// 分页结果类型
import type { PageResult } from '../types/api'
// 笔记与推荐相关类型
import type {
  Note,                 // 笔记详情
  NoteAiSuggestion,     // AI 建议
  NoteAiSuggestionQuery,// AI 建议请求参数
  NotePayload,          // 笔记写入载荷
  NoteQuery,            // 笔记查询参数
  NoteSummary,          // 笔记摘要
  RecommendationFeedback,       // 推荐行为上报
  SectionPreference,            // 小节偏好
} from '../types/note'

// 把笔记查询对象序列化为查询串（只拼有值的字段）
function toSearchParams(query: NoteQuery): string {
  const params = new URLSearchParams()
  // 以下逐项判断：有值才写入
  if (query.isPinned !== undefined) params.set('isPinned', String(query.isPinned))
  if (query.isArchived !== undefined) params.set('isArchived', String(query.isArchived))
  if (query.page !== undefined) params.set('page', String(query.page))
  if (query.size !== undefined) params.set('size', String(query.size))
  if (query.keyword !== undefined && query.keyword !== '') params.set('keyword', query.keyword)
  const serialized = params.toString()
  // 有参数加 ?，否则返回空串
  return serialized === '' ? '' : `?${serialized}`
}

// 笔记接口集合
export const noteApi = {
  // 列表（分页 + 条件）
  list: (query: NoteQuery = {}) => request<PageResult<NoteSummary>>(`/api/notes${toSearchParams(query)}`),
  // 详情
  detail: (id: number) => request<Note>(`/api/notes/${id}`),
  // 新建
  create: (payload: NotePayload) => post<Note>('/api/notes', payload),
  // 更新
  update: (id: number, payload: NotePayload) => put<Note>(`/api/notes/${id}`, payload),
  // 删除
  remove: (id: number) => del<null>(`/api/notes/${id}`),
  // 置顶/取消置顶
  togglePin: (id: number) => patch<Note>(`/api/notes/${id}/pin`),
  // 归档/取消归档
  toggleArchive: (id: number) => patch<Note>(`/api/notes/${id}/archive`),
  // 重建索引
  reindex: (id: number) => post<Note>(`/api/notes/${id}/reindex`),
  // —— 实时推荐 ——
  // AI 建议：POST 携带正文，支持 AbortSignal 中止
  aiSuggestions: (payload: NoteAiSuggestionQuery, signal?: AbortSignal) =>
    request<NoteAiSuggestion[]>('/api/notes/ai-suggestions', {
      method: 'POST',
      body: JSON.stringify(payload),
      signal,
    }),
  // 上报推荐行为（查看/添加/换一批）
  recommendationFeedback: (payload: RecommendationFeedback) =>
    post<null>('/api/notes/recommendation-feedback', payload),
  // 查询本人插入偏好
  recommendationPreferenceSummary: () =>
    request<SectionPreference[]>('/api/notes/recommendation-feedback/summary'),
}
