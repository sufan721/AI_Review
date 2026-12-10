<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { messageApi } from '../api/message'
import { useAuthStore } from '../stores/auth'
import { useMessagesStore } from '../stores/messages'
import type { UserBrief } from '../types/message'

const store = useMessagesStore()
const auth = useAuthStore()

const keyword = ref('')
const searchResults = ref<UserBrief[]>([])
const searchOpen = ref(false)
const searching = ref(false)
const draft = ref('')
const error = ref('')
const messageListEl = ref<HTMLElement | null>(null)

const currentUserId = computed(() => auth.user?.id ?? null)

onMounted(async () => {
  try {
    await store.fetchConversations()
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '会话加载失败'
  }
  store.connect()
})

onBeforeUnmount(() => {
  store.disconnect()
})

watch(
  () => store.messages.length,
  async () => {
    await nextTick()
    if (messageListEl.value) messageListEl.value.scrollTop = messageListEl.value.scrollHeight
  },
)

async function onSearch(): Promise<void> {
  const kw = keyword.value.trim()
  if (kw === '') return
  searching.value = true
  searchOpen.value = true
  error.value = ''
  try {
    searchResults.value = await messageApi.searchUsers(kw)
  } catch (caught) {
    searchResults.value = []
    error.value = caught instanceof Error ? caught.message : '搜索失败'
  } finally {
    searching.value = false
  }
}

async function onSelectUser(user: UserBrief): Promise<void> {
  searchOpen.value = false
  keyword.value = ''
  searchResults.value = []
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
  try {
    await store.send(content)
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '发送失败'
  }
}

function initialOf(name: string): string {
  return (name || '?').slice(0, 1).toUpperCase()
}

function formatTime(value: string): string {
  if (!value) return ''
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return ''
  const h = String(date.getHours()).padStart(2, '0')
  const m = String(date.getMinutes()).padStart(2, '0')
  return `${h}:${m}`
}
</script>

<template>
  <div class="chat-page">
    <!-- 顶部全局搜索 -->
    <div class="search-bar">
      <div class="search-box">
        <input
          v-model="keyword"
          class="search-input"
          type="text"
          placeholder="搜索用户（用户名 / 昵称 / 姓名）"
          @keydown.enter.prevent="onSearch"
        />
        <button class="btn" type="button" :disabled="keyword.trim() === ''" @click="onSearch">搜索</button>
      </div>
      <div v-if="searchOpen" class="search-results">
        <p v-if="searching" class="muted">搜索中…</p>
        <p v-else-if="searchResults.length === 0" class="muted">未找到匹配用户。</p>
        <button
          v-for="user in searchResults"
          :key="user.id"
          class="search-result"
          type="button"
          @click="onSelectUser(user)"
        >
          <span class="avatar avatar--sm">{{ initialOf(user.displayName) }}</span>
          <span class="result-name">{{ user.displayName }}</span>
          <span class="muted">{{ user.username }}</span>
        </button>
      </div>
    </div>

    <p v-if="error !== ''" class="form-error">{{ error }}</p>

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
          <span class="avatar">{{ initialOf(conv.peer.displayName) }}</span>
          <span class="conv-main">
            <span class="conv-top">
              <strong class="conv-name">{{ conv.peer.displayName }}</strong>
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
            <span class="avatar avatar--sm">{{ initialOf(store.activeConversation.peer.displayName) }}</span>
            <strong>{{ store.activeConversation.peer.displayName }}</strong>
          </header>
          <div ref="messageListEl" class="message-list">
            <p v-if="store.messages.length === 0" class="muted empty">还没有消息，发一条吧。</p>
            <div
              v-for="msg in store.messages"
              :key="msg.id"
              class="msg-row"
              :class="msg.senderId === currentUserId ? 'mine' : 'theirs'"
            >
              <div class="bubble">{{ msg.content }}</div>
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
  height: calc(100vh - var(--space-16));
  min-height: 0;
}
.search-bar {
  position: relative;
  flex: none;
  padding-bottom: var(--space-4);
}
.search-box {
  display: flex;
  gap: 8px;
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
  top: 100%;
  left: 50%;
  z-index: 20;
  width: min(520px, calc(100vw - 48px));
  transform: translateX(-50%);
  margin-top: 4px;
  padding: 6px;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg);
  box-shadow: var(--shadow-lg);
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
.bubble {
  max-width: 70%;
  padding: 8px 12px;
  border-radius: var(--radius);
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.5;
  font-size: 14px;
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

.avatar {
  flex: none;
  display: grid;
  place-items: center;
  width: 40px;
  height: 40px;
  border-radius: 50%;
  background: var(--bg-sunken);
  color: var(--fg);
  font-weight: 600;
}
.avatar--sm {
  width: 28px;
  height: 28px;
  font-size: 13px;
}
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
  .conv-list {
    width: 96px;
  }
  .conv-main,
  .conv-time {
    display: none;
  }
}
</style>
