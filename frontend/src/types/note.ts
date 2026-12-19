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

export type NotePayload = {
  title: string
  content: string
}

export type NoteQuery = {
  isPinned?: boolean
  isArchived?: boolean
  page?: number
  size?: number
  keyword?: string
}

export type NoteAiSuggestionQuery = {
  noteId: number | null
  title: string
  content: string
  count?: number
  headings?: string[]
}

export type NoteAiSuggestion = {
  text: string
  section: string | null
}

/** 推荐行为：曝光 / 查看详情 / 添加 / 换一批。 */
export type RecommendationFeedbackAction = 'SHOWN' | 'VIEWED' | 'INSERTED' | 'REFRESH'

export type RecommendationFeedback = {
  noteId: number | null
  section: string
  suggestionText: string
  action: RecommendationFeedbackAction
}

/** 用户近期最常「添加」建议的目标小节统计。 */
export type SectionPreference = {
  section: string
  insertCount: number
}
