<script setup lang="ts">
import { computed } from 'vue'
import type { NoteSummary } from '../../types/note'

const props = defineProps<{ note: NoteSummary; reindexing?: boolean }>()

/** 绿灯已索引、黄灯未索引、红灯索引失败。 */
const indexState = computed(() => {
  if (props.note.indexStatus === 'INDEXED') return { label: '已索引', dot: 'index-dot--ready' }
  if (props.note.indexStatus === 'FAILED') return { label: '索引失败', dot: 'index-dot--failed' }
  return { label: '未索引', dot: 'index-dot--pending' }
})

/** 兼容后端输出的 2026-11-29 10:00:00 与 ISO 形式，列表只显示到分钟。 */
function formatTime(value?: string): string {
  if (value === undefined || value === '') return '—'
  return value.replace('T', ' ').replace(/:\d{2}(\.\d+)?$/, '')
}

const emit = defineEmits<{
  open: [id: number]
  togglePin: [id: number]
  toggleArchive: [id: number]
  remove: [note: NoteSummary]
  reindex: [id: number]
}>()
</script>

<template>
  <li class="item card-hover">
    <div class="main-wrap">
      <button class="main" type="button" @click="emit('open', note.id)">
        <span class="main-left">
          <span class="title">
            <span :class="['index-dot', indexState.dot]" :title="indexState.label" :aria-label="indexState.label" role="img"></span>
            <span v-if="note.isPinned" class="badge badge-pin">置顶</span>
            <span v-if="note.isArchived" class="badge">已归档</span>
            <span :class="['text', { untitled: note.title === '' }]">{{ note.title === '' ? '无标题' : note.title }}</span>
          </span>
          <span v-if="note.highlight" class="snippet" v-html="note.highlight"></span>
        </span>
        <span class="time">
          <span>创建 {{ formatTime(note.createdAt) }}</span>
          <span>修改 {{ formatTime(note.updatedAt) }}</span>
        </span>
      </button>
    </div>
    <div class="actions">
      <button
        v-if="note.indexStatus !== 'INDEXED'"
        class="btn"
        type="button"
        :disabled="reindexing"
        :aria-busy="reindexing ? 'true' : undefined"
        @click="emit('reindex', note.id)"
      >
        <svg v-if="reindexing" class="spin" viewBox="0 0 24 24" aria-hidden="true">
          <path d="M21 12a9 9 0 1 1-6.22-8.56" fill="none" stroke="currentColor"
            stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
        </svg>
        {{ reindexing ? '正在加入索引中…' : (note.indexStatus === 'FAILED' ? '重试索引' : '加入索引') }}
      </button>
      <button class="btn" type="button" @click="emit('togglePin', note.id)">
        {{ note.isPinned ? '取消置顶' : '置顶' }}
      </button>
      <button class="btn" type="button" @click="emit('toggleArchive', note.id)">
        {{ note.isArchived ? '取消归档' : '归档' }}
      </button>
      <button class="btn danger" type="button" @click="emit('remove', note)">删除</button>
    </div>
  </li>
</template>

<style scoped>
.item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 16px;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg);
}

.main-wrap {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.main {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 0;
  border: none;
  background: none;
  color: inherit;
  text-align: left;
}

.title {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.main-left {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  flex: 1;
}

.snippet {
  font-size: 13px;
  line-height: 1.5;
  color: var(--fg-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  word-break: break-all;
}

.snippet :deep(mark) {
  color: var(--danger);
  background: transparent;
  font-weight: 600;
}

.text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.untitled {
  color: var(--fg-muted);
}

.badge {
  flex: none;
  padding: 1px 6px;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  color: var(--fg-muted);
  font-size: 12px;
}

.badge-pin {
  border-color: var(--accent);
  color: var(--accent);
}

.index-dot {
  flex: none;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--fg-subtle);
}

.index-dot--ready {
  background: var(--success);
}

.index-dot--pending {
  background: var(--warning);
}

.index-dot--failed {
  background: var(--danger);
}

.time {
  flex: none;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
  color: var(--fg-muted);
  font-size: 13px;
  line-height: 1.35;
}

.actions {
  display: flex;
  gap: 6px;
}

.actions .btn {
  padding: 4px 10px;
  font-size: 13px;
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.actions .btn:disabled {
  opacity: 0.7;
  cursor: progress;
}

.spin {
  width: 13px;
  height: 13px;
  animation: spin 0.8s linear infinite;
}

@keyframes spin {
  to { transform: rotate(360deg); }
}

.danger {
  color: var(--danger);
}
</style>
