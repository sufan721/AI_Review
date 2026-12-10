import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { messageApi } from '../api/message'
import { getToken } from '../api/request'
import { useAuthStore } from './auth'
import type { Conversation, Message, MessageEvent } from '../types/message'

export const useMessagesStore = defineStore('messages', () => {
  const conversations = ref<Conversation[]>([])
  const activeId = ref<number | null>(null)
  const messages = ref<Message[]>([])
  const loading = ref(false)
  const sending = ref(false)
  let closeStream: (() => void) | null = null

  const activeConversation = computed(() => conversations.value.find((c) => c.id === activeId.value) ?? null)
  const totalUnread = computed(() => conversations.value.reduce((sum, c) => sum + c.unreadCount, 0))

  async function fetchConversations(): Promise<void> {
    conversations.value = await messageApi.listConversations()
  }

  async function openConversation(id: number): Promise<void> {
    activeId.value = id
    messages.value = await messageApi.messages(id)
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
    const tempId = -Date.now()
    const optimistic: Message = {
      id: tempId,
      conversationId,
      senderId: useAuthStore().user?.id ?? -1,
      content,
      createdAt: new Date().toISOString(),
    }
    messages.value.push(optimistic)
    sending.value = true
    try {
      const saved = await messageApi.send(conversationId, content)
      messages.value = messages.value.map((item) => (item.id === tempId ? saved : item))
      await fetchConversations()
    } catch (caught) {
      messages.value = messages.value.filter((item) => item.id !== tempId)
      throw caught
    } finally {
      sending.value = false
    }
  }

  function handleEvent(event: MessageEvent): void {
    if (event.type !== 'new_message') return
    void fetchConversations()
    if (event.conversationId === activeId.value) {
      void messageApi.messages(event.conversationId).then((list) => {
        messages.value = list
      })
    }
  }

  function connect(): void {
    if (closeStream !== null) return
    closeStream = openStream(handleEvent)
  }

  function disconnect(): void {
    closeStream?.()
    closeStream = null
  }

  return {
    conversations,
    activeId,
    messages,
    loading,
    sending,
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

/** 基于 fetch 的 SSE 客户端（可带 Authorization 头），返回关闭函数。 */
function openStream(onEvent: (event: MessageEvent) => void): () => void {
  let closed = false
  let controller: AbortController | null = null

  async function run(): Promise<void> {
    const token = getToken()
    if (token === null) return
    controller = new AbortController()
    try {
      const response = await fetch('/api/messages/stream', {
        headers: { Authorization: `Bearer ${token}` },
        signal: controller.signal,
      })
      if (!response.ok || response.body === null) throw new Error('stream failed')
      const reader = response.body.getReader()
      const decoder = new TextDecoder()
      let buffer = ''
      while (!closed) {
        const { done, value } = await reader.read()
        if (done) break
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
                // 忽略无法解析的事件
              }
            }
          }
        }
      }
    } catch {
      // 连接中断，稍后重连
    } finally {
      if (!closed) setTimeout(() => void run(), 3000)
    }
  }

  void run()

  return () => {
    closed = true
    controller?.abort()
  }
}
