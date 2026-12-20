// 笔记索引状态联合类型
export type IndexStatus = 'PENDING' | 'INDEXED' | 'FAILED'

/** 列表项，后端不下发正文。 */
export type NoteSummary = {
  id: number
  title: string
  isPinned: boolean
  isArchived: boolean
  indexStatus: IndexStatus
  indexError?: string
  createdAt: string
  updatedAt: string
  /** 关键词搜索命中的匹配片段（后端已 HTML 转义，仅含 <mark> 标签）；普通列表为空。 */
  highlight?: string
}

// 笔记详情
export type Note = {
  id: number
  title: string
  content: string
  isPinned: boolean
  isArchived: boolean
  contentVersion: number
  indexStatus: IndexStatus
  indexError?: string
  createdAt: string
  updatedAt: string
}

// 笔记写入载荷
export type NotePayload = {
  title: string
  content: string
}

// 笔记查询参数
export type NoteQuery = {
  isPinned?: boolean
  isArchived?: boolean
  page?: number
  size?: number
  keyword?: string
}

// —— 实时推荐相关 ——

// AI 建议请求参数
export type NoteAiSuggestionQuery = {
  noteId: number | null    // 笔记 id（新建为 null）
  title: string            // 标题
  content: string          // 正文
  count?: number           // 建议条数
  headings?: string[]      // 已有小节标题
}

// 一条 AI 建议
export type NoteAiSuggestion = {
  text: string            // 建议文本
  section: string | null  // 归属小节（null 表示无归属/笔记末尾）
}

/** 推荐行为：曝光 / 查看详情 / 添加 / 换一批。 */
export type RecommendationFeedbackAction = 'SHOWN' | 'VIEWED' | 'INSERTED' | 'REFRESH'

// 推荐行为上报载荷
export type RecommendationFeedback = {
  noteId: number | null   // 笔记 id（新建为 null）
  section: string         // 目标小节
  suggestionText: string  // 建议片段
  action: RecommendationFeedbackAction // 行为类型
}

/** 用户近期最常「添加」建议的目标小节统计。 */
export type SectionPreference = {
  section: string      // 目标小节（或「笔记末尾」）
  insertCount: number  // 被添加次数
}
