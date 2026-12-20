import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { messageApi } from '../api/message'
import { getToken } from '../api/request'
import { useAuthStore } from './auth'
import type { Conversation, Message, MessageEvent } from '../types/message'

// 消息--前端：会话状态、乐观发送与 SSE 消息推送。
export const useMessagesStore = defineStore('messages', () => {
  const conversations = ref<Conversation[]>([])
  const activeId = ref<number | null>(null)
  const messages = ref<Message[]>([])
  const loading = ref(false)
  const sending = ref(false)
  const streamStatus = ref<'idle' | 'connecting' | 'connected' | 'reconnecting'>('idle')
  let closeStream: (() => void) | null = null
  let messageRequestSeq = 0
  let nextTemporaryId = -1
  const pendingMessages = new Map<number, Message>()
  const confirmedMessages = new Map<number, Message>()

  const activeConversation = computed(() => conversations.value.find((c) => c.id === activeId.value) ?? null)
  const totalUnread = computed(() => conversations.value.reduce((sum, c) => sum + c.unreadCount, 0))

  async function fetchConversations(): Promise<void> {
    conversations.value = await messageApi.listConversations()
  }
  async function openConversation(id: number): Promise<void> {
    if (activeId.value !== id) messages.value = []
    activeId.value = id
    await refreshMessages(id)
  }

  async function refreshMessages(id: number): Promise<void> {
    const seq = ++messageRequestSeq
    const list = await messageApi.messages(id)
    if (activeId.value !== id || seq !== messageRequestSeq) return
    for (const item of list) confirmedMessages.delete(item.id)
    const confirmed = [...confirmedMessages.values()].filter((item) => item.conversationId === id)
    const pending = [...pendingMessages.values()].filter((item) => item.conversationId === id)
    messages.value = [...list, ...confirmed, ...pending]
    const conv = conversations.value.find((c) => c.id === id)
    if (conv) conv.unreadCount = 0
  }

  async function startConversation(userId: number): Promise<number> {
    const conv = await messageApi.createConversation(userId)
    // 直接把返回的会话插进列表：少一次列表请求，点搜索结果立刻能看到新会话
    const index = conversations.value.findIndex((item) => item.id === conv.id)
    if (index >= 0) conversations.value.splice(index, 1, conv)
    else conversations.value.unshift(conv)
    return conv.id
  }

  async function send(content: string): Promise<void> {
    const conversationId = activeId.value
    if (conversationId === null) return
    // 乐观上屏：点击发送立刻出现消息，不等服务端返回
    const tempId = nextTemporaryId--
    const optimistic: Message = {
      id: tempId,
      conversationId,
      senderId: useAuthStore().user?.id ?? -1,
      content,
      createdAt: new Date().toISOString(),
    }
    pendingMessages.set(tempId, optimistic)
    messages.value.push(optimistic)
    sending.value = true
    try {
      let saved: Message
      try {
        saved = await messageApi.send(conversationId, content)
      } catch (caught) {
        pendingMessages.delete(tempId)
        if (activeId.value === conversationId) {
          messages.value = messages.value.filter((item) => item.id !== tempId)
        }
        throw caught
      }
      pendingMessages.delete(tempId)
      confirmedMessages.set(saved.id, saved)
      if (activeId.value === conversationId) {
        messageRequestSeq += 1
        const alreadySaved = messages.value.some((item) => item.id === saved.id)
        messages.value = messages.value.filter((item) => item.id !== tempId)
        if (!alreadySaved) messages.value.push(saved)
      }
      try {
        await Promise.all([
          fetchConversations(),
          activeId.value === conversationId ? refreshMessages(conversationId) : Promise.resolve(),
        ])
      } catch {
        throw new Error('消息已发送，但会话刷新失败，请稍后重新打开会话')
      }
    } finally {
      sending.value = pendingMessages.size > 0
    }
  }

  function handleEvent(event: MessageEvent): void {
    if (event.type !== 'new_message') return
    void fetchConversations().catch((error: unknown) => {
      console.error('刷新会话列表失败', error)
    })
    if (event.conversationId === activeId.value) {
      void refreshMessages(event.conversationId).catch((error: unknown) => {
        console.error('刷新会话消息失败', error)
      })
    }
  }

  function connect(): void {
    if (closeStream !== null) return
    streamStatus.value = 'connecting'
    closeStream = openStream(handleEvent, (status) => { streamStatus.value = status })
  }

  function disconnect(): void {
    closeStream?.()
    closeStream = null
    streamStatus.value = 'idle'
  }

  return {
    conversations,
    activeId,
    messages,
    loading,
    sending,
    streamStatus,
    activeConversation,
    totalUnread,
    fetchConversations,
    openConversation,
    startConversation,
    send,
    connect,
    disconnect,
  }
})

/** 消息队列--前端：通过 SSE 接收后端经 Kafka 广播的事件，浏览器不直连 Kafka。 */
/** 基于 fetch 的 SSE 客户端（可带 Authorization 头），返回关闭函数。 */
function openStream(
  onEvent: (event: MessageEvent) => void,
  onStatus: (status: 'connected' | 'reconnecting') => void,
): () => void {
  let closed = false
  let controller: AbortController | null = null
  let retryTimer: ReturnType<typeof setTimeout> | null = null
  let watchdog: ReturnType<typeof setTimeout> | null = null
  let attempts = 0

  function armWatchdog(current: AbortController): void {
    if (watchdog !== null) clearTimeout(watchdog)
    watchdog = setTimeout(() => current.abort(), 75000)
  }

  async function run(): Promise<void> {
    let connectedAt: number | null = null
    try {
      const token = getToken()
      if (token === null) throw new Error('missing access token')
      controller = new AbortController()
      armWatchdog(controller)
      const response = await fetch('/api/messages/stream', {
        headers: { Authorization: `Bearer ${token}` },
        signal: controller.signal,
      })
      const contentType = response.headers.get('content-type')?.split(';')[0].trim().toLowerCase()
      if (!response.ok || response.body === null || contentType !== 'text/event-stream') {
        await response.body?.cancel()
        throw new Error('invalid event stream response')
      }
      if (closed) return
      connectedAt = Date.now()
      onStatus('connected')
      const reader = response.body.getReader()
      const decoder = new TextDecoder()
      let buffer = ''
      while (!closed) {
        const { done, value } = await reader.read()
        if (done) break
        armWatchdog(controller)
        if (connectedAt !== null && Date.now() - connectedAt >= 10000) attempts = 0
        buffer += decoder.decode(value, { stream: true })
        let index: number
        while ((index = buffer.indexOf('\n')) >= 0) {
          const line = buffer.slice(0, index).trim()
          buffer = buffer.slice(index + 1)
          if (line.startsWith('data:')) {
            const payload = line.slice(5).trim()
            if (payload !== '') {
              try {
                onEvent(JSON.parse(payload) as MessageEvent)
              } catch {
                // Ignore malformed push events; history remains available through the REST API.
              }
            }
          }
        }
      }
    } catch {
      // Connection status is shown in the page; reconnect after a bounded delay.
    } finally {
      if (watchdog !== null) {
        clearTimeout(watchdog)
        watchdog = null
      }
      if (!closed) {
        onStatus('reconnecting')
        const delay = Math.min(1000 * 2 ** Math.min(attempts, 5), 30000)
        attempts += 1
        retryTimer = setTimeout(() => {
          retryTimer = null
          void run()
        }, delay)
      }
    }
  }

  void run()

  return () => {
    closed = true
    if (retryTimer !== null) clearTimeout(retryTimer)
    if (watchdog !== null) clearTimeout(watchdog)
    controller?.abort()
  }
}
