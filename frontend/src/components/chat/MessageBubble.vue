<script setup lang="ts">
import { computed } from 'vue'
import MarkdownRenderer from '../markdown/MarkdownRenderer.vue'
import CitationCard from './CitationCard.vue'
import { useAuthStore } from '../../stores/auth'
import { formatBeijingTime } from '../../utils/dateTime'
import type { ChatMessage } from '../../types/chat'

const props = defineProps<{ message: ChatMessage }>()
const auth = useAuthStore()

const isUser = computed(() => props.message.role === 'user')
// AI 聊天头像：暖黄光晕中的渐变字母 A（public/avatars/ai-warm.png）
const aiAvatar = '/avatars/ai-warm.png'
const userAvatar = computed(() => auth.user?.avatarUrl ?? '')
const userInitial = computed(() => {
  const name = auth.user?.nickname || auth.user?.username || '我'
  return name.slice(0, 1).toUpperCase()
})
</script>

<template>
  <article class="bubble" :class="`bubble--${message.role}`">
    <div class="bubble__avatar">
      <img v-if="isUser && userAvatar !== ''" :src="userAvatar" alt="我" class="avatar" />
      <span v-else-if="isUser" class="avatar">{{ userInitial }}</span>
      <img v-else :src="aiAvatar" alt="助手" class="avatar" />
    </div>
    <div class="bubble__content">
      <div class="bubble__body">
        <p v-if="isUser" class="plain">{{ message.content }}</p>
        <p v-else-if="message.streaming && message.content === ''" class="streaming-hint">正在生成…</p>
        <template v-else-if="!isUser">
          <MarkdownRenderer :content="message.content" />
          <span v-if="message.streaming" class="streaming-caret" aria-hidden="true">▍</span>
        </template>
        <div v-if="!isUser && message.citations?.length" class="citations">
          <p class="citations__title">引用</p>
          <CitationCard v-for="citation in message.citations" :key="citation.chunkId" :citation="citation" />
        </div>
      </div>
      <time class="bubble__time" :datetime="message.createdAt">{{ formatBeijingTime(message.createdAt) }}</time>
    </div>
  </article>
</template>

<style scoped>
.bubble {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 14px 0;
  border-bottom: 1px solid var(--border);
}
.bubble--user {
  flex-direction: row-reverse;
}
.bubble__avatar {
  flex: none;
}
.bubble__content {
  min-width: 0;
  max-width: calc(100% - 46px);
}
.bubble--user .bubble__content {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
}
.bubble__body {
  padding: 9px 13px;
  border-radius: var(--radius);
  background: var(--bg-soft);
}
.bubble--user .bubble__body {
  background: var(--accent-soft);
}
.plain {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
}
.streaming-hint {
  margin: 0;
  color: var(--fg-muted);
  font-size: 13px;
}
/* 静态光标：只标识「仍在生成」，不做闪烁动画 */
.streaming-caret {
  display: inline-block;
  margin-left: 2px;
  color: var(--accent);
}
.bubble__time {
  display: block;
  margin-top: 4px;
  font-size: 11px;
  color: var(--fg-subtle);
}
.citations {
  margin-top: 10px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.citations__title {
  margin: 0;
  font-size: 12px;
  color: var(--fg-muted);
}
</style>
