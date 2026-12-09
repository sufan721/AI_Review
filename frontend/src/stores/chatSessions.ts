import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { chatApi } from '../api/chat'
import type { ChatMessage, ChatSession, SelectedScope } from '../types/chat'
import { isScopeEmpty } from '../utils/chat'

/**
 * 统一会话 store：列表、当前会话、消息、范围、搜索、提问。
 * 会话不再区分 chat/rag；范围为空走普通聊天，非空走 RAG。
 */
export const useChatSessionsStore = defineStore('chatSessions', () => {
  const sessions = ref<ChatSession[]>([])
  const current = ref<ChatSession | null>(null)
  const messages = ref<ChatMessage[]>([])
  const scope = ref<SelectedScope>({})
  const loading = ref(false)
  const asking = ref(false)
  const error = ref('')

  const currentId = computed(() => current.value?.id ?? null)

  /** 加载会话列表；不传 keyword 时取全部。 */
  async function fetchList(keyword?: string): Promise<void> {
    loading.value = true
    error.value = ''
    try {
      sessions.value = await chatApi.list(keyword)
    } catch (caught) {
      error.value = caught instanceof Error ? caught.message : '会话加载失败'
      throw caught
    } finally {
      loading.value = false
    }
  }

  /** 新建会话：服务端会复用已有空会话，不会重复堆积。 */
  async function create(): Promise<ChatSession> {
    error.value = ''
    try {
      const session = await chatApi.create()
      sessions.value = [session, ...sessions.value.filter((item) => item.id !== session.id)]
      return session
    } catch (caught) {
      error.value = caught instanceof Error ? caught.message : '新建会话失败'
      throw caught
    }
  }

  /** 选中并加载一个会话；无 id 时清空当前对话区。 */
  async function select(id: number | null): Promise<void> {
    error.value = ''
    if (id === null) {
      current.value = null
      messages.value = []
      scope.value = {}
      return
    }
    const found = sessions.value.find((session) => session.id === id)
    current.value = found ?? {
      id,
      mode: 'chat',
      title: '',
      createdAt: '',
      updatedAt: '',
      firstMessageAt: null,
      contextTurns: 3,
      contextSummary: null,
    }
    loading.value = true
    try {
      const page = await chatApi.messages(id)
      messages.value = page.messages
      scope.value = page.selectedScope ?? {}
    } catch (caught) {
      error.value = caught instanceof Error ? caught.message : '会话加载失败'
      throw caught
    } finally {
      loading.value = false
    }
  }

  function setScope(next: SelectedScope): void {
    scope.value = next
  }

  /** 范围条变更即持久化，不提问也保留；空范围清空服务端快照。 */
  async function persistScope(next: SelectedScope): Promise<void> {
    setScope(next)
    if (current.value === null) return
    error.value = ''
    try {
      const updated = await chatApi.update(current.value.id, { selectedScope: next })
      current.value = updated
      sessions.value = sessions.value.map((item) => (item.id === updated.id ? updated : item))
    } catch (caught) {
      error.value = caught instanceof Error ? caught.message : '范围保存失败'
      throw caught
    }
  }

  /** 同步会话对象到列表与当前会话，避免重复代码。 */
  function applySession(updated: ChatSession): void {
    sessions.value = sessions.value.map((item) => (item.id === updated.id ? updated : item))
    if (current.value?.id === updated.id) current.value = updated
  }

  /** 增加上下文轮数；无会话时忽略。 */
  async function increaseContext(): Promise<void> {
    if (current.value === null) throw new Error('请先选择或新建会话')
    error.value = ''
    try {
      applySession(await chatApi.increaseContext(current.value.id))
    } catch (caught) {
      error.value = caught instanceof Error ? caught.message : '增加上下文失败'
      throw caught
    }
  }

  /** 压缩上下文：把历史对话交给模型摘要。 */
  async function compressContext(modelId?: string | null): Promise<void> {
    if (current.value === null) throw new Error('请先选择或新建会话')
    error.value = ''
    try {
      applySession(await chatApi.compressContext(current.value.id, modelId))
    } catch (caught) {
      error.value = caught instanceof Error ? caught.message : '压缩上下文失败'
      throw caught
    }
  }

  async function rename(id: number, title: string): Promise<void> {
    error.value = ''
    try {
      const updated = await chatApi.update(id, { title })
      sessions.value = sessions.value.map((item) => (item.id === updated.id ? updated : item))
      if (current.value?.id === updated.id) current.value = updated
    } catch (caught) {
      error.value = caught instanceof Error ? caught.message : '重命名失败'
      throw caught
    }
  }

  async function remove(id: number): Promise<void> {
    error.value = ''
    try {
      await chatApi.remove(id)
      sessions.value = sessions.value.filter((session) => session.id !== id)
      if (current.value?.id === id) await select(null)
    } catch (caught) {
      error.value = caught instanceof Error ? caught.message : '删除会话失败'
      throw caught
    }
  }

  /** 统一提问：有范围走 RAG，无范围走普通聊天；可指定文本模型。 */
  async function ask(question: string, modelId?: string | null): Promise<void> {
    const text = question.trim()
    if (text === '') throw new Error('请输入问题')
    if (current.value === null) throw new Error('请先选择或新建会话')

    asking.value = true
    error.value = ''
    try {
      const base = isScopeEmpty(scope.value)
        ? { question: text }
        : { question: text, selectedScope: scope.value }
      // 仅在选定模型时带上 modelId，缺省让服务端回退默认模型
      const payload = modelId ? { ...base, modelId } : base
      const result = await chatApi.ask(current.value.id, payload)
      messages.value = [...messages.value, result.userMessage, result.assistantMessage]
      // 首条提问后服务端会生成标题与首条消息时间，同步回列表与当前会话；
      // 同时把该会话移到列表最前，与后端「按最近活跃时间排序」保持一致
      if (result.session) {
        current.value = result.session
        const updated = result.session
        sessions.value = [updated, ...sessions.value.filter((item) => item.id !== updated.id)]
      }
    } catch (caught) {
      error.value = caught instanceof Error ? caught.message : '提问失败'
      throw caught
    } finally {
      asking.value = false
    }
  }

  function reset(): void {
    sessions.value = []
    current.value = null
    messages.value = []
    scope.value = {}
    loading.value = false
    asking.value = false
    error.value = ''
  }

  return {
    sessions,
    current,
    currentId,
    messages,
    scope,
    loading,
    asking,
    error,
    fetchList,
    create,
    select,
    setScope,
    persistScope,
    rename,
    remove,
    increaseContext,
    compressContext,
    ask,
    reset,
  }
})
