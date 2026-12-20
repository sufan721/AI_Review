<!-- 消息--前端：私信会话、用户搜索、乐观发送与 SSE 实时刷新。 -->
<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { messageApi } from '../api/message'
import { useAuthStore } from '../stores/auth'
import { useMessagesStore } from '../stores/messages'
import UserAvatar from '../components/chat/UserAvatar.vue'
import { formatBeijingTime } from '../utils/dateTime'
import { isNearScrollBottom } from '../utils/chat'
import type { UserBrief } from '../types/message'

const store = useMessagesStore()
const auth = useAuthStore()

const keyword = ref('')
const searchResults = ref<UserBrief[]>([])
const searchOpen = ref(false)
const searching = ref(false)
const searchError = ref('')
const composing = ref(false)
const draft = ref('')
const error = ref('')
const messageListEl = ref<HTMLElement | null>(null)
const searchBoxEl = ref<HTMLElement | null>(null)
/** 贴底时才自动跟随新消息；用户上翻查看历史时不强行拉回底部。 */
const stickToBottom = ref(true)

// 输入即搜索：防抖 + 丢弃过期响应，避免快速输入时旧结果覆盖新结果
let searchTimer: ReturnType<typeof setTimeout> | undefined
let searchSeq = 0

const currentUserId = computed(() => auth.user?.id ?? null)

onMounted(async () => {
  document.addEventListener('click', onDocumentClick)
  try {
    await store.fetchConversations()
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '会话加载失败'
  }
  store.connect()
})

onBeforeUnmount(() => {
  document.removeEventListener('click', onDocumentClick)
  clearSearchTimer()
  store.disconnect()
})

function scrollToBottom(): void {
  const el = messageListEl.value
  if (el !== null) el.scrollTop = el.scrollHeight
}

function onMessagesScroll(): void {
  const el = messageListEl.value
  if (el !== null) {
    stickToBottom.value = isNearScrollBottom(el.scrollHeight, el.scrollTop, el.clientHeight)
  }
}

// 乐观上屏是 push，SSE 收到新消息是整体替换数组，两种变化都要跟随
watch(
  [() => store.messages.length, () => store.messages],
  async () => {
    await nextTick()
    if (stickToBottom.value) scrollToBottom()
  },
)

// 切换会话回到最新消息，不把上一个会话的滚动位置带过来
watch(() => store.activeId, async () => {
  stickToBottom.value = true
  await nextTick()
  scrollToBottom()
})

function clearSearchTimer(): void {
  if (searchTimer !== undefined) {
    clearTimeout(searchTimer)
    searchTimer = undefined
  }
}

async function runSearch(): Promise<void> {
  const kw = keyword.value.trim()
  if (kw === '') {
    // 让仍在途的旧请求失效，避免返回后把下拉重新撑开
    searchSeq += 1
    clearSearchTimer()
    searchResults.value = []
    searchOpen.value = false
    searching.value = false
    searchError.value = ''
    return
  }
  const seq = ++searchSeq
  searching.value = true
  searchOpen.value = true
  searchError.value = ''
  try {
    const users = await messageApi.searchUsers(kw)
    if (seq !== searchSeq) return
    searchResults.value = users
  } catch (caught) {
    if (seq !== searchSeq) return
    searchResults.value = []
    searchError.value = caught instanceof Error ? caught.message : '搜索失败'
  } finally {
    if (seq === searchSeq) searching.value = false
  }
}

// 输入完成即自动搜索，无需点击按钮；中文输入法组合期间不触发
watch(keyword, () => {
  if (composing.value) return
  clearSearchTimer()
  searchTimer = setTimeout(() => void runSearch(), 250)
})

function onCompositionEnd(): void {
  composing.value = false
  clearSearchTimer()
  searchTimer = setTimeout(() => void runSearch(), 250)
}

// 回车可跳过防抖立即搜索
function onEnter(): void {
  clearSearchTimer()
  void runSearch()
}

function onSearchFocus(): void {
  if (keyword.value.trim() !== '' && (searchResults.value.length > 0 || searching.value || searchError.value !== '')) {
    searchOpen.value = true
  }
}

function onDocumentClick(event: MouseEvent): void {
  if (searchBoxEl.value?.contains(event.target as Node) === true) return
  searchOpen.value = false
}

async function onSelectUser(user: UserBrief): Promise<void> {
  clearSearchTimer()
  searchSeq += 1
  searchOpen.value = false
  keyword.value = ''
  searchResults.value = []
  searchError.value = ''
  error.value = ''
  try {
    const id = await store.startConversation(user.id)
    await store.openConversation(id)
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '发起聊天失败'
  }
}

async function onSelectConversation(id: number): Promise<void> {
  error.value = ''
  try {
    await store.openConversation(id)
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '消息加载失败'
  }
}

async function onSend(): Promise<void> {
  const content = draft.value.trim()
  if (content === '') return
  draft.value = ''
  error.value = ''
  // 发送一律回到最底部：无论刚才是否在上翻历史
  stickToBottom.value = true
  await nextTick()
  scrollToBottom()
  try {
    await store.send(content)
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '发送失败'
  }
}

/** 展示名：后端不返回 displayName，优先昵称、其次用户名，绝不显示问号。 */
function displayLabel(user: UserBrief): string {
  const value = user.displayName || user.nickname || user.username || '用户'
  return value.trim() || '用户'
}

/** 与后端时间口径一致：先看北京时间再取 HH:mm，避免浏览器时区造成偏移。 */
function formatTime(value: string): string {
  const full = formatBeijingTime(value)
  return full.length >= 16 ? full.slice(11, 16) : ''
}
</script>

<template>
  <div class="chat-page">
    <!-- 顶部全局搜索：输入即搜索，结果下拉紧贴输入框 -->
    <div class="search-bar">
      <div ref="searchBoxEl" class="search-box">
        <input
          v-model="keyword"
          class="search-input"
          type="text"
          autocomplete="off"
          placeholder="输入用户名 / 昵称，自动搜索"
          @compositionstart="composing = true"
          @compositionend="onCompositionEnd"
          @keydown.enter.prevent="onEnter"
          @keydown.esc.prevent="searchOpen = false"
          @focus="onSearchFocus"
        />
        <div v-if="searchOpen" class="search-results">
          <p v-if="searching" class="muted">搜索中…</p>
          <p v-else-if="searchError !== ''" class="muted">{{ searchError }}</p>
          <p v-else-if="searchResults.length === 0" class="muted">未找到匹配用户。</p>
          <button
            v-for="user in searchResults"
            :key="user.id"
            class="search-result"
            type="button"
            @click="onSelectUser(user)"
          >
            <UserAvatar :user="user" size="sm" />
            <span class="result-name">{{ displayLabel(user) }}</span>
            <span class="muted">{{ user.username }}</span>
          </button>
        </div>
      </div>
    </div>

    <p v-if="error !== ''" class="form-error">{{ error }}</p>
    <p v-if="store.streamStatus === 'reconnecting'" class="form-error" role="status">
      实时消息连接中断，正在重试；期间可重新打开会话查看消息。
    </p>

    <div class="chat-layout">
      <!-- 左侧会话列表 -->
      <aside class="conv-list">
        <p v-if="store.conversations.length === 0" class="muted empty">暂无会话，搜索用户发起聊天。</p>
        <button
          v-for="conv in store.conversations"
          :key="conv.id"
          class="conv-item"
          :class="{ active: conv.id === store.activeId }"
          type="button"
          @click="onSelectConversation(conv.id)"
        >
          <UserAvatar :user="conv.peer" />
          <span class="conv-main">
            <span class="conv-top">
              <strong class="conv-name">{{ displayLabel(conv.peer) }}</strong>
              <span class="muted conv-time">{{ formatTime(conv.updatedAt) }}</span>
            </span>
            <span class="conv-preview">{{ conv.latestMessage === '' ? '开始聊天' : conv.latestMessage }}</span>
          </span>
          <span v-if="conv.unreadCount > 0" class="badge-dot">{{ conv.unreadCount > 99 ? '99+' : conv.unreadCount }}</span>
        </button>
      </aside>

      <!-- 右侧聊天窗口 -->
      <section class="chat-window">
        <template v-if="store.activeConversation">
          <header class="chat-head">
            <UserAvatar :user="store.activeConversation.peer" size="sm" />
            <strong>{{ displayLabel(store.activeConversation.peer) }}</strong>
          </header>
          <div ref="messageListEl" class="message-list" @scroll.passive="onMessagesScroll">
            <p v-if="store.messages.length === 0" class="muted empty">还没有消息，发一条吧。</p>
            <div
              v-for="msg in store.messages"
              :key="msg.id"
              class="msg-row"
              :class="msg.senderId === currentUserId ? 'mine' : 'theirs'"
            >
              <div class="msg-content">
                <div class="bubble">{{ msg.content }}</div>
                <time class="msg-time" :datetime="msg.createdAt">{{ formatTime(msg.createdAt) }}</time>
              </div>
            </div>
          </div>
          <footer class="composer">
            <input
              v-model="draft"
              class="composer-input"
              type="text"
              placeholder="输入消息…"
              @keydown.enter.prevent="onSend"
            />
            <button class="btn btn-primary" type="button" :disabled="draft.trim() === '' || store.sending" @click="onSend">
              {{ store.sending ? '发送中…' : '发送' }}
            </button>
          </footer>
        </template>
        <div v-else class="chat-empty">
          <p class="muted">选择左侧会话，或在上方搜索用户发起聊天。</p>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.chat-page {
  display: flex;
  flex-direction: column;
  /* .body 的上下 padding 分别是 --space-8 / --space-12，这里精确填满内容区。
     原先写的 --space-16 主题里并不存在，会让整条 height 失效，卡片只按内容高度撑开。 */
  height: calc(100vh - var(--space-8) - var(--space-12));
  min-height: 360px;
}
.search-bar {
  position: relative;
  /* 下拉要盖在下方 chat-layout 的顶边框之上，避免被那条线割开 */
  z-index: 30;
  flex: none;
  padding-bottom: var(--space-4);
}
.search-box {
  position: relative; /* 下拉以输入框为基准：同宽、紧贴其下 */
  display: flex;
  max-width: 520px;
  margin: 0 auto;
}
.search-input {
  flex: 1;
  padding: 9px 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg);
  color: var(--fg);
  font-family: inherit;
  font-size: 14px;
  outline: none;
}
.search-input:focus {
  border-color: var(--accent);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--accent) 16%, transparent);
}
.search-results {
  position: absolute;
  top: calc(100% + 6px);
  left: 0;
  right: 0;
  z-index: 20;
  max-height: 320px;
  overflow-y: auto;
  padding: 6px;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg);
  box-shadow: var(--shadow-lg);
}
.search-results > p {
  margin: 0;
  padding: 8px 10px;
}
.search-result {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 8px 10px;
  border: none;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--fg);
  text-align: left;
  cursor: pointer;
}
.search-result:hover {
  background: var(--bg-soft);
}
.result-name {
  font-weight: 500;
}
.search-result .muted {
  margin-left: auto;
  font-size: 13px;
}

.chat-layout {
  display: flex;
  flex: 1;
  min-height: 0;
  border: 1px solid var(--border);
  border-radius: var(--radius-lg);
  overflow: hidden;
  background: var(--bg);
}
.conv-list {
  flex: none;
  width: 280px;
  border-right: 1px solid var(--border);
  overflow-y: auto;
  padding: 8px;
}
.conv-item {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 10px;
  border: none;
  border-radius: var(--radius);
  background: transparent;
  color: var(--fg);
  text-align: left;
  cursor: pointer;
}
.conv-item:hover {
  background: var(--bg-soft);
}
.conv-item.active {
  background: var(--accent-soft);
}
.conv-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.conv-top {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}
.conv-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 14px;
}
.conv-time {
  flex: none;
  font-size: 12px;
}
.conv-preview {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--fg-muted);
  font-size: 13px;
}

.chat-window {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}
.chat-head {
  flex: none;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 16px;
  border-bottom: 1px solid var(--border);
}
.message-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.msg-row {
  display: flex;
}
.msg-row.mine {
  justify-content: flex-end;
}
.msg-row.theirs {
  justify-content: flex-start;
}
.msg-content {
  display: flex;
  flex-direction: column;
  gap: 4px;
  max-width: 70%;
}
.bubble {
  padding: 8px 12px;
  border-radius: var(--radius);
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.5;
  font-size: 14px;
}
.msg-time {
  font-size: 11px;
  line-height: 1;
  color: var(--fg-subtle);
}
.mine .msg-time {
  text-align: right;
}
.mine .bubble {
  background: var(--accent);
  color: var(--accent-fg);
}
.theirs .bubble {
  background: var(--bg-soft);
  color: var(--fg);
}
.composer {
  flex: none;
  display: flex;
  gap: 8px;
  padding: 12px;
  border-top: 1px solid var(--border);
}
.composer-input {
  flex: 1;
  padding: 9px 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg);
  color: var(--fg);
  font-family: inherit;
  font-size: 14px;
  outline: none;
}
.composer-input:focus {
  border-color: var(--accent);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--accent) 16%, transparent);
}
.chat-empty {
  flex: 1;
  display: grid;
  place-items: center;
}

/* 头像（图片 / 首字母回退）统一由 UserAvatar 组件提供 */
.badge-dot {
  flex: none;
  min-width: 20px;
  height: 20px;
  padding: 0 6px;
  border-radius: 10px;
  background: var(--danger);
  color: #fff;
  font-size: 12px;
  line-height: 20px;
  text-align: center;
}
.muted {
  color: var(--fg-muted);
}
.empty {
  padding: 24px 0;
  text-align: center;
  font-size: 13px;
}
.form-error {
  margin: 0 0 8px;
  color: var(--danger);
  font-size: 13px;
}

@media (max-width: 640px) {
  /* 窄屏时 .body 的上下 padding 变为 --space-6 / --space-10 */
  .chat-page {
    height: calc(100vh - var(--space-6) - var(--space-10));
  }
  .conv-list {
    width: 96px;
  }
  .conv-main,
  .conv-time {
    display: none;
  }
}
</style>
