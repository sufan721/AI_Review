import { del, getToken, patch, post, request } from './request'
import type {
  AskMessagePayload,
  AskRagPayload,
  AskResult,
  AskStreamEvent,
  ChatMessage,
  ChatMessagePage,
  Citation,
  ChatModelOption,
  ChatSession,
  SelectedScope,
} from '../types/chat'

export const chatApi = {
  /** 会话列表；keyword 非空时服务端按标题或消息正文过滤。 */
  list: (keyword?: string) =>
    request<ChatSession[]>(
      keyword === undefined || keyword.trim() === ''
        ? '/api/chat/sessions'
        : `/api/chat/sessions?keyword=${encodeURIComponent(keyword.trim())}`,
    ),
  create: () => post<ChatSession>('/api/chat/sessions', {}),
  /** 改名和/或更新范围；字段为 undefined 时不改动。 */
  update: (id: number, payload: { title?: string; selectedScope?: SelectedScope }) =>
    patch<ChatSession>(`/api/chat/sessions/${id}`, payload),
  remove: (id: number) => del<null>(`/api/chat/sessions/${id}`),
  messages: (id: number) => request<ChatMessagePage>(`/api/chat/sessions/${id}/messages`),
  /** 统一提问：带 selectedScope 走 RAG，不带则普通聊天。 */
  ask: (id: number, payload: AskMessagePayload) =>
    post<AskResult>(`/api/chat/sessions/${id}/messages`, payload),
  /**
   * 流式提问：SSE 依次推送 user / citations / delta / done / error。
   * 返回取消函数，切换会话时可直接中断；取消后不再回调 error。
   */
  askStream: (
    id: number,
    payload: AskMessagePayload,
    onEvent: (event: AskStreamEvent) => void,
  ): (() => void) => {
    const controller = new AbortController()
    const token = getToken()
    void (async () => {
      try {
        const response = await fetch(`/api/chat/sessions/${id}/messages/stream`, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            ...(token === null ? {} : { Authorization: `Bearer ${token}` }),
          },
          body: JSON.stringify(payload),
          signal: controller.signal,
        })
        if (!response.ok || response.body === null) {
          // 后端 Result.fail 会把原因放进 JSON 的 message；带上状态码，避免只报
          // 「连接失败」让人分不清是没登录、没权限、没重启还是服务真挂了。
          let detail = ''
          try {
            const parsed = JSON.parse(await response.text()) as { message?: unknown }
            if (typeof parsed.message === 'string') detail = parsed.message
          } catch {
            // 响应体不是 JSON 时忽略，保留状态码信息
          }
          const hint = response.status === 404 || response.status === 405
            ? '（接口不存在，请确认后端已重启到含流式接口的版本）'
            : ''
          throw new Error(`${detail === '' ? '流式问答连接失败' : detail}（HTTP ${response.status}）${hint}`)
        }

        const reader = response.body.getReader()
        const decoder = new TextDecoder()
        let buffer = ''
        let eventName = ''
        const dispatch = (raw: string): void => {
          if (raw === '') return
          let parsed: unknown
          try {
            parsed = JSON.parse(raw)
          } catch {
            return
          }
          switch (eventName) {
            case 'user':
              onEvent({ type: 'user', message: parsed as ChatMessage })
              break
            case 'citations':
              onEvent({ type: 'citations', citations: parsed as Citation[] })
              break
            case 'delta':
              onEvent({ type: 'delta', delta: parsed as string })
              break
            case 'done':
              onEvent({ type: 'done', result: parsed as AskResult })
              break
            case 'error':
              onEvent({ type: 'error', message: (parsed as { message: string }).message ?? '生成失败' })
              break
          }
        }

        while (true) {
          const { done, value } = await reader.read()
          if (done) break
          buffer += decoder.decode(value, { stream: true })
          let index: number
          while ((index = buffer.indexOf('\n')) >= 0) {
            const line = buffer.slice(0, index).trim()
            buffer = buffer.slice(index + 1)
            if (line === '') {
              eventName = ''
            } else if (line.startsWith('event:')) {
              eventName = line.slice(6).trim()
            } else if (line.startsWith('data:')) {
              dispatch(line.slice(5).trim())
            }
          }
        }
      } catch (caught) {
        if (!controller.signal.aborted) {
          onEvent({
            type: 'error',
            message: caught instanceof Error ? caught.message : '流式问答失败',
          })
        }
      }
    })()
    return () => controller.abort()
  },
  /** 兼容旧客户端。 */
  askRag: (id: number, payload: AskRagPayload) =>
    post<AskResult>(`/api/rag/sessions/${id}/messages`, payload),
  /** 问答页 chat 模型列表（脱敏）：由后端调用远端 API 的 /models 实时返回；refresh 跳过缓存。 */
  models: (refresh = false) =>
    request<ChatModelOption[]>(`/api/chat/models${refresh ? '?refresh=true' : ''}`),
  /** 增强提示词：按 chat 模型改写用户输入。 */
  enhancePrompt: (question: string, modelId?: string | null) =>
    post<{ enhanced: string }>('/api/chat/enhance-prompt', { question, modelId }),
  /** 增加上下文：调大提问时带入的历史轮数。 */
  increaseContext: (id: number) =>
    post<ChatSession>(`/api/chat/sessions/${id}/context/increase`, {}),
  /** 压缩上下文：把历史对话交给模型摘要，可选指定模型。 */
  compressContext: (id: number, modelId?: string | null) =>
    post<ChatSession>(`/api/chat/sessions/${id}/context/compress`, { modelId }),
  /** 语音转文字：上传浏览器录音，返回识别出的文本。 */
  transcribe: (audio: Blob, filename: string) => {
    const form = new FormData()
    form.append('file', audio, filename)
    return request<{ text: string }>('/api/chat/transcribe', { method: 'POST', body: form })
  },
}
