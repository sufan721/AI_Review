<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import Composer from '../components/chat/Composer.vue'
import MessageBubble from '../components/chat/MessageBubble.vue'
import ScopePicker from '../components/chat/ScopePicker.vue'
import { chatApi } from '../api/chat'
import { useChatSessionsStore } from '../stores/chatSessions'
import { formatBeijingTime } from '../utils/dateTime'
import { isNearScrollBottom } from '../utils/chat'
import type { ChatModelOption, SelectedScope } from '../types/chat'

const route = useRoute()
const router = useRouter()
const store = useChatSessionsStore()

const pageError = ref('')
const askError = ref('')
const modelsError = ref('')
const renamingId = ref<number | null>(null)
const renameText = ref('')

// 提问输入与 chat 模型选择；TTS/STT 属于语音能力，配置在设置里，不在对话输入框出现。
const question = ref('')
const modelId = ref<string | null>(null)
const models = ref<ChatModelOption[]>([])
const modelsLoading = ref(false)
const enhancing = ref(false)

// ---- 消息区自动贴底 ----
const messagesEl = ref<HTMLElement | null>(null)
const messagesInnerEl = ref<HTMLElement | null>(null)
/** 只有贴着底部时才自动跟随；用户上翻查看历史时不强行拉回。 */
const stickToBottom = ref(true)
let contentObserver: ResizeObserver | null = null

function scrollToBottom(): void {
  const el = messagesEl.value
  if (el !== null) el.scrollTop = el.scrollHeight
}

function onMessagesScroll(): void {
  const el = messagesEl.value
  if (el !== null) {
    stickToBottom.value = isNearScrollBottom(el.scrollHeight, el.scrollTop, el.clientHeight)
  }
}

/**
 * 观察消息内容高度而不是消息数组：流式回答是逐段往同一条消息里追加文本，
 * markdown / 引用卡片的渲染高度也会变化，只有实际内容尺寸变化才需要跟随。
 */
watch(messagesInnerEl, (el) => {
  contentObserver?.disconnect()
  contentObserver = null
  if (el === null || typeof ResizeObserver === 'undefined') return
  contentObserver = new ResizeObserver(() => {
    if (stickToBottom.value) scrollToBottom()
  })
  contentObserver.observe(el)
}, { flush: 'post' })

// 流式 delta 每次替换消息数组就立即贴底；ResizeObserver 再补上
// markdown / 引用卡片 / 图片等随后撑高内容的情况。
watch(() => store.messages, () => {
  if (stickToBottom.value) scrollToBottom()
}, { flush: 'post' })

onBeforeUnmount(() => contentObserver?.disconnect())

// 切换会话回到最新消息，不把上一个会话的滚动位置带过来
watch(() => store.currentId, async () => {
  stickToBottom.value = true
  await nextTick()
  scrollToBottom()
})

function parseId(value: unknown): number | null {
  const raw = Array.isArray(value) ? value[0] : value
  const id = Number(raw)
  return Number.isInteger(id) && id > 0 ? id : null
}

async function loadList(): Promise<void> {
  pageError.value = ''
  try {
    await store.fetchList()
  } catch (caught) {
    pageError.value = caught instanceof Error ? caught.message : '会话加载失败'
  }
}

/** 根据路由同步选中的会话；无 id 时选列表第一个，但不新建会话。 */
async function syncSelection(): Promise<void> {
  const routeId = parseId(route.params.id)
  if (routeId !== null) {
    if (store.currentId !== routeId) await store.select(routeId)
  } else if (store.sessions.length > 0) {
    // 先加载再补地址：原来只 replace 就 return，要等 replace 触发的 watch 再 select，
    // 地址先变、消息后到，加载提示插拔连同消息整批替换，视觉上就是闪一下。
    const firstId = store.sessions[0].id
    if (store.currentId !== firstId) await store.select(firstId)
    await router.replace({ name: 'chats', params: { id: String(firstId) } })
    return
  } else {
    await store.select(null)
    return
  }

  // 知识库详情页「开始问答」带 knowledgeBaseId 进入：空会话预设范围
  const kbId = parseId(route.query.knowledgeBaseId)
  if (kbId !== null && store.messages.length === 0) {
    const next: SelectedScope = { knowledgeBaseId: kbId }
    await onScopeChange(next)
    await router.replace({ name: 'chats', params: { id: String(store.currentId) } })
  }
}

/** 拉取远端 API 的模型清单；不重载会话、消息或输入内容；失败时保留当前列表与选择。 */
async function refreshChatModels(force = false): Promise<void> {
  if (modelsLoading.value) return
  modelsLoading.value = true
  modelsError.value = ''
  try {
    const next = await chatApi.models(force)
    models.value = next
    // 始终显式带上 modelId，确保提问用的就是下拉选中的远端模型
    if (modelId.value === null || !next.some((model) => model.id === modelId.value)) {
      modelId.value = next[0]?.id ?? null
    }
  } catch (caught) {
    modelsError.value = caught instanceof Error ? caught.message : '远端模型列表获取失败'
  } finally {
    modelsLoading.value = false
  }
}

onMounted(async () => {
  await loadList()
  await syncSelection()
  await refreshChatModels()
})

watch(() => route.params.id, () => {
  void syncSelection()
})

async function createSession(): Promise<void> {
  pageError.value = ''
  try {
    const session = await store.create()
    await loadList()
    await router.push({ name: 'chats', params: { id: String(session.id) } })
    await store.select(session.id)
  } catch (caught) {
    pageError.value = caught instanceof Error ? caught.message : '新建会话失败'
  }
}

async function removeSession(id: number): Promise<void> {
  if (!window.confirm('确定删除这个会话吗？此操作不可撤销。')) return
  pageError.value = ''
  try {
    const wasCurrent = store.currentId === id
    await store.remove(id)
    if (wasCurrent) {
      const next = store.sessions[0]
      await router.replace(
        next === undefined
          ? { name: 'chats' }
          : { name: 'chats', params: { id: String(next.id) } },
      )
      await store.select(next?.id ?? null)
    }
  } catch (caught) {
    pageError.value = caught instanceof Error ? caught.message : '删除会话失败'
  }
}

function startRename(id: number, title: string): void {
  renamingId.value = id
  renameText.value = title
}

async function commitRename(): Promise<void> {
  const id = renamingId.value
  renamingId.value = null
  const title = renameText.value.trim()
  if (id === null || title === '') return
  try {
    await store.rename(id, title)
  } catch (caught) {
    pageError.value = caught instanceof Error ? caught.message : '重命名失败'
  }
}

function cancelRename(): void {
  renamingId.value = null
  renameText.value = ''
}

async function onScopeChange(next: SelectedScope): Promise<void> {
  askError.value = ''
  try {
    await store.persistScope(next)
  } catch (caught) {
    askError.value = caught instanceof Error ? caught.message : '范围保存失败'
  }
}

async function ask(text: string): Promise<void> {
  askError.value = ''
  // 点击发送立刻清空：用户消息立即上屏，输入框马上可继续输入
  question.value = ''
  // 发送即回到最底部：即便刚才在翻历史，本次提问与后续流式回答都从最新处跟随
  stickToBottom.value = true
  await nextTick()
  scrollToBottom()
  try {
    await store.askStream(text, modelId.value)
  } catch (caught) {
    question.value = text
    askError.value = caught instanceof Error ? caught.message : '提问失败'
  }
}

/** 增强提示词：用当前 chat 模型改写输入，回填输入框。 */
async function enhance(): Promise<void> {
  const text = question.value.trim()
  if (text === '' || enhancing.value) return
  enhancing.value = true
  askError.value = ''
  try {
    const result = await chatApi.enhancePrompt(text, modelId.value)
    question.value = result.enhanced
  } catch (caught) {
    askError.value = caught instanceof Error ? caught.message : '提示词增强失败'
  } finally {
    enhancing.value = false
  }
}

const hasCurrent = computed(() => store.currentId !== null)
</script>

<template>
  <section class="workspace">
    <!-- 左栏：历史会话 -->
    <aside class="sidebar">
      <div class="sidebar__head">
        <h1>问答</h1>
        <button class="btn btn-primary" type="button" @click="createSession">新建会话</button>
      </div>
      <p v-if="pageError !== ''" class="form-error">{{ pageError }}</p>
      <p v-if="store.loading && store.sessions.length === 0" class="muted">加载中…</p>
      <p v-else-if="store.sessions.length === 0" class="muted sidebar__empty">
        还没有会话，点「新建会话」开始。
      </p>
      <ul v-else class="session-list">
        <li
          v-for="session in store.sessions"
          :key="session.id"
          class="session"
          :class="{ 'session--active': session.id === store.currentId }"
        >
          <template v-if="renamingId === session.id">
            <input
              v-model="renameText"
              class="rename"
              type="text"
              maxlength="60"
              @keydown.enter.prevent="commitRename"
              @keydown.esc.prevent="cancelRename"
              @blur="commitRename"
            />
          </template>
          <template v-else>
            <RouterLink
              class="session__link"
              :to="{ name: 'chats', params: { id: String(session.id) } }"
            >
              <span class="session__title">{{ session.title || `会话 ${session.id}` }}</span>
              <time
                v-if="session.firstMessageAt"
                class="session__time"
                :datetime="session.firstMessageAt"
              >{{ formatBeijingTime(session.firstMessageAt) }}</time>
            </RouterLink>
            <span class="session__actions">
              <button
                class="icon-btn"
                type="button"
                title="重命名"
                @click="startRename(session.id, session.title)"
              >✎</button>
              <button
                class="icon-btn"
                type="button"
                title="删除"
                @click="removeSession(session.id)"
              >✕</button>
            </span>
          </template>
        </li>
      </ul>
    </aside>

    <!-- 右栏：对话区 -->
    <section class="chat">
      <template v-if="hasCurrent">
        <header class="chat__head">
          <div class="chat__head-copy">
            <h2>{{ store.current?.title || '新会话' }}</h2>
            <p class="muted">选择知识库或指定资料进行知识增强，不选则直接聊天。</p>
          </div>
          <ScopePicker
            :key="store.currentId ?? 'empty'"
            :model-value="store.scope"
            @update:model-value="onScopeChange"
          />
        </header>

        <p v-if="askError !== ''" class="form-error">{{ askError }}</p>
        <p v-if="modelsError !== ''" class="form-error">
          模型列表获取失败：{{ modelsError }}
        </p>
        <div class="chat__status"><span v-if="store.loading" class="muted">加载中…</span></div>

        <div ref="messagesEl" class="messages" @scroll.passive="onMessagesScroll">
          <div ref="messagesInnerEl">
            <MessageBubble
              v-for="message in store.messages"
              :key="message.id"
              :message="message"
            />
          </div>
        </div>

        <Composer
          v-model:question="question"
          v-model:model-id="modelId"
          :models="models"
          :models-loading="modelsLoading"
          :enhancing="enhancing"
          :disabled="store.asking"
          @submit="ask"
          @refresh-models="refreshChatModels(true)"
          @enhance="enhance"
        />
      </template>
      <div v-else class="chat__placeholder">
        <p class="muted">从左侧选择一个会话，或新建一个开始问答。</p>
      </div>
    </section>
  </section>
</template>

<style scoped>
.workspace {
  display: grid;
  grid-template-columns: 300px minmax(0, 1fr);
  gap: 0;
  height: calc(100vh - 96px);
  min-height: 520px;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  overflow: hidden;
  background: var(--bg);
}
.sidebar {
  display: flex;
  flex-direction: column;
  min-width: 0;
  border-right: 1px solid var(--border);
  background: var(--bg-soft);
}
.sidebar__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 14px;
}
.sidebar__head h1 {
  margin: 0;
  font-size: 18px;
}
.session-list {
  list-style: none;
  margin: 0;
  padding: 0 8px 12px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.session {
  display: flex;
  align-items: center;
  border-radius: var(--radius);
  padding: 2px 4px;
}
.session--active {
  background: var(--accent-soft);
}
.session__link {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 8px 8px;
  color: var(--fg);
  text-decoration: none;
}
.session__title {
  font-size: 14px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.session__time {
  font-size: 11px;
  color: var(--fg-subtle);
}
.session__actions {
  display: flex;
  gap: 2px;
  opacity: 0;
}
.session:hover .session__actions {
  opacity: 1;
}
.icon-btn {
  border: none;
  background: transparent;
  color: var(--fg-muted);
  cursor: pointer;
  padding: 4px 6px;
  border-radius: var(--radius-sm);
  font-size: 13px;
}
.icon-btn:hover {
  background: var(--bg);
  color: var(--fg);
}
.rename {
  width: 100%;
  margin: 4px 0;
  padding: 6px 8px;
  border: 1px solid var(--accent);
  border-radius: var(--radius);
  background: var(--bg);
  color: var(--fg);
  font-family: inherit;
  font-size: 14px;
}
.muted {
  color: var(--fg-muted);
  font-size: 12px;
}
.sidebar__empty {
  padding: 24px 14px;
  text-align: center;
}
.chat {
  display: flex;
  flex-direction: column;
  min-width: 0;
  padding: 16px 20px 32px;
  overflow: hidden;
}
.chat__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
  margin-bottom: var(--space-4);
}
.chat__head-copy {
  min-width: 0;
}
.chat__head h2 {
  margin: 0 0 4px;
  font-size: 18px;
  font-weight: 600;
}
.chat__head .muted {
  margin: 0;
}
.chat__placeholder {
  display: grid;
  place-items: center;
  flex: 1;
}
/* 固定占位高度：加载提示出现/消失时不再推动下方消息区，避免整页抖一下 */
.chat__status {
  flex: none;
  min-height: 20px;
  font-size: 12px;
}
.messages {
  flex: 1;
  overflow-y: auto;
  margin: 14px 0;
  padding-right: 4px;
  min-height: 0;
}
.empty {
  padding: 40px 0;
  text-align: center;
}
@media (max-width: 900px) {
  .chat__head {
    flex-direction: column;
  }
}
</style>
