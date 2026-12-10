export type ChatMode = 'chat' | 'rag'

export type ResourceType = 'NOTE' | 'DOCUMENT'

/** 用户可引用资料的范围标记；与知识库资源共用同一套类型名。 */
export type ScopedResource = {
  resourceType: ResourceType
  resourceId: number
}

/** 一次知识库问答的授权范围：知识库或若干本人资料，二选一。 */
export type SelectedScope = {
  knowledgeBaseId?: number
  resourceIds?: ScopedResource[]
}

export type Citation = {
  ordinal: number
  chunkId: string
  resourceType: ResourceType
  resourceId: number
  resourceName: string
  contentSnapshot: string
}

export type ChatMessage = {
  id: number
  role: 'user' | 'assistant'
  content: string
  createdAt: string
  citations?: Citation[]
  /** 流式生成中的临时消息：正文逐段追加，结束后由服务端消息替换。 */
  streaming?: boolean
}

export type ChatSession = {
  id: number
  mode: ChatMode
  title: string
  createdAt: string
  updatedAt: string
  /** 首条用户消息的时间；为空表示尚未提问，列表不显示时间。 */
  firstMessageAt: string | null
  /** 提问时带入的历史对话轮数。 */
  contextTurns: number
  /** 压缩后的历史对话摘要。 */
  contextSummary: string | null
}

/** 回看会话时服务端返回的消息与当时保存的范围快照。 */
export type ChatMessagePage = {
  messages: ChatMessage[]
  selectedScope: SelectedScope | null
}

/** 问答页可选文本模型（脱敏）：由后端调用远端 API 的 /models 返回，不含 apiKey / baseUrl。 */
export type ChatModelOption = {
  id: string
  name: string
  enabled: boolean
}

export type AskMessagePayload = {
  question: string
  selectedScope?: SelectedScope
  /** 选定文本模型 id；缺省时服务端回退默认模型。 */
  modelId?: string | null
}

/** 兼容旧客户端的类型别名。 */
export type AskChatPayload = {
  question: string
}

export type AskRagPayload = {
  question: string
  selectedScope: SelectedScope
}

/** 提问成功后服务端回传的本轮 user/assistant 两条消息，以及可能已更新标题的会话。 */
export type AskResult = {
  userMessage: ChatMessage
  assistantMessage: ChatMessage
  session: ChatSession
}

/** 流式提问的服务端推送：用户消息即时到达，AI 正文按 delta 分段到达。 */
export type AskStreamEvent =
  | { type: 'user'; message: ChatMessage }
  | { type: 'citations'; citations: Citation[] }
  | { type: 'delta'; delta: string }
  | { type: 'done'; result: AskResult }
  | { type: 'error'; message: string }
