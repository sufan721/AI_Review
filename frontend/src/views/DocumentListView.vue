<!-- 资料附件--前端：资料上传、索引状态、下载与删除管理。 -->
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { documentApi } from '../api/document'
import MarkdownRenderer from '../components/markdown/MarkdownRenderer.vue'
import type { Document, DocumentSummary } from '../types/document'

const documents = ref<DocumentSummary[]>([])
const selected = ref<Document | null>(null)
const error = ref('')
const loading = ref(false)
const uploading = ref(false)
const reindexingIds = ref<number[]>([])
const input = ref<HTMLInputElement | null>(null)

interface IndexState {
  label: string
  dotClass: string
  chipClass: string
}

/** 与笔记列表共用同一套状态语义：绿灯已索引、黄灯未索引、红灯索引失败。 */
function getIndexState(status: string): IndexState {
  if (status === 'INDEXED') return { label: '已索引', dotClass: 'index-dot--ready', chipClass: 'chip--success' }
  if (status === 'FAILED') return { label: '索引失败', dotClass: 'index-dot--failed', chipClass: 'chip--danger' }
  return { label: '未索引', dotClass: 'index-dot--pending', chipClass: 'chip--warning' }
}

function statusHint(document: DocumentSummary): string {
  if (document.indexStatus === 'FAILED' && document.indexError) return document.indexError
  return getIndexState(document.indexStatus).label
}

const selectedIndexState = computed(() =>
  selected.value === null ? null : getIndexState(selected.value.indexStatus),
)

function isReindexing(id: number): boolean {
  return reindexingIds.value.includes(id)
}

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    documents.value = (await documentApi.list(1, 100)).records
    // 有文件就默认打开第一份，右侧不再停在「选择左侧文件查看内容」的空白态；
    // 已选中且仍在列表里时保持原选择，避免上传/删除后跳走。
    const stillThere = selected.value !== null
      && documents.value.some((item) => item.id === selected.value?.id)
    if (!stillThere && documents.value.length > 0) {
      await openDocument(documents.value[0])
    }
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '文件加载失败'
  } finally {
    loading.value = false
  }
}

async function upload(event: Event): Promise<void> {
  const files = Array.from((event.target as HTMLInputElement).files ?? [])
  const markdownFiles = files.filter(
    (file) => file.name.toLowerCase().endsWith('.md') || file.type === 'text/markdown',
  )
  if (markdownFiles.length === 0) return

  uploading.value = true
  error.value = ''
  const failed: string[] = []
  try {
    for (const file of markdownFiles) {
      try {
        await documentApi.upload(file)
      } catch {
        failed.push(file.name)
      }
    }
    await load()
    if (failed.length > 0) error.value = `${failed.length} 个文件上传失败：${failed.join('、')}`
  } finally {
    uploading.value = false
    if (input.value) input.value.value = ''
  }
}

async function openDocument(document: DocumentSummary): Promise<void> {
  try {
    selected.value = await documentApi.detail(document.id)
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '文件读取失败'
  }
}

async function remove(document: DocumentSummary): Promise<void> {
  if (!window.confirm(`删除“${document.fileName}”？`)) return
  try {
    await documentApi.remove(document.id)
    if (selected.value?.id === document.id) selected.value = null
    await load()
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '文件删除失败'
  }
}

async function reindex(document: DocumentSummary): Promise<void> {
  if (isReindexing(document.id)) return
  reindexingIds.value = [...reindexingIds.value, document.id]
  error.value = ''
  try {
    await documentApi.reindex(document.id)
    await load()
    if (selected.value?.id === document.id) selected.value = await documentApi.detail(document.id)
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '重新索引失败'
  } finally {
    reindexingIds.value = reindexingIds.value.filter((id) => id !== document.id)
  }
}

function formatSize(size: number): string {
  if (size < 1024) return `${size} B`
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`
  return `${(size / 1024 / 1024).toFixed(1)} MB`
}

function formatTime(value: string): string {
  return value.replace('T', ' ').replace(/:\d{2}(\.\d+)?$/, '')
}

onMounted(load)
</script>

<template>
  <section class="page">
    <header class="page-head">
      <div class="page-head__text">
        <h1 class="page-title">Markdown 文件</h1>
        <p class="page-sub">上传并管理可用于知识库索引的 Markdown 资料</p>
      </div>
      <div class="page-head__actions">
        <label class="btn btn-primary upload" :class="{ 'is-busy': uploading }">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="M12 16V4M7 9l5-5 5 5" fill="none" stroke="currentColor" stroke-width="1.8"
              stroke-linecap="round" stroke-linejoin="round" />
            <path d="M4 16v3a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1v-3" fill="none" stroke="currentColor"
              stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
          {{ uploading ? '上传中…' : '上传 md' }}
          <input
            ref="input"
            type="file"
            accept=".md,text/markdown"
            multiple
            :disabled="uploading"
            @change="upload"
          />
        </label>
      </div>
    </header>

    <p v-if="error !== ''" class="form-error">{{ error }}</p>
    <p v-if="loading" class="muted">加载中…</p>

    <div v-else-if="documents.length === 0" class="empty">
      <p class="empty__title">还没有 Markdown 文件</p>
      <p class="empty__text">上传 md 文件后即可在这里预览并关联到知识库</p>
    </div>

    <div v-else class="workspace">
      <ul class="list">
        <li
          v-for="document in documents"
          :key="document.id"
          :class="['item card-hover', { 'is-selected': selected?.id === document.id }]"
          @click="openDocument(document)"
        >
          <button
            class="file"
            type="button"
            :aria-pressed="selected?.id === document.id"
          >
            <span class="file__name">{{ document.fileName }}</span>
            <span class="file__meta">
              <span
                :class="['index-dot', getIndexState(document.indexStatus).dotClass]"
                role="img"
                :aria-label="statusHint(document)"
                :title="statusHint(document)"
              ></span>
              <span>{{ getIndexState(document.indexStatus).label }}</span>
              <span class="file__sep">·</span>
              <span>{{ formatSize(document.fileSize) }}</span>
            </span>
          </button>

          <div class="item__actions" @click.stop>
            <button
              v-if="document.indexStatus !== 'INDEXED'"
              class="icon-btn"
              type="button"
              :disabled="isReindexing(document.id)"
              :aria-busy="isReindexing(document.id)"
              :aria-label="isReindexing(document.id)
                ? '正在加入索引中'
                : (document.indexStatus === 'FAILED' ? '重新索引' : '加入索引')"
              :title="isReindexing(document.id)
                ? '正在加入索引中'
                : (document.indexStatus === 'FAILED' ? '重新索引' : '加入索引')"
              @click="reindex(document)"
            >
              <svg
                class="refresh-icon"
                :class="{ 'is-spinning': isReindexing(document.id) }"
                viewBox="0 0 24 24"
                aria-hidden="true"
              >
                <path d="M21 12a9 9 0 1 1-6.22-8.56" fill="none" stroke="currentColor"
                  stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
                <path d="M21 3v6h-6" fill="none" stroke="currentColor" stroke-width="2"
                  stroke-linecap="round" stroke-linejoin="round" />
              </svg>
            </button>
            <button
              class="icon-btn danger"
              type="button"
              aria-label="删除文件"
              title="删除文件"
              @click="remove(document)"
            >
              <svg viewBox="0 0 24 24" aria-hidden="true">
                <path d="M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v5M14 11v5"
                  fill="none" stroke="currentColor" stroke-width="1.8"
                  stroke-linecap="round" stroke-linejoin="round" />
              </svg>
            </button>
          </div>
        </li>
      </ul>

      <article v-if="selected && selectedIndexState" class="preview card">
        <header class="preview__head">
          <div class="preview__head-main">
            <h2 :title="selected.fileName">{{ selected.fileName }}</h2>
            <p>{{ formatSize(selected.fileSize) }} · 更新于 {{ formatTime(selected.updatedAt) }}</p>
          </div>
          <span :class="['chip', selectedIndexState.chipClass]">
            <span :class="['index-dot', selectedIndexState.dotClass]" aria-hidden="true"></span>
            {{ selectedIndexState.label }}
          </span>
        </header>
        <div class="preview__body">
          <MarkdownRenderer :content="selected.content" />
        </div>
      </article>
      <div v-else class="preview-empty card">选择左侧文件查看内容</div>
    </div>
  </section>
</template>

<style scoped>
/* 透明文件输入必须相对上传按钮定位；否则 inset:0 会相对视口铺满整页，
   盖住下方文件列表，表现为「点文件名查看内容没反应」。 */
.upload {
  position: relative;
}

.upload :deep(input) {
  position: absolute;
  inset: 0;
  opacity: 0;
  cursor: pointer;
}

.upload.is-busy {
  opacity: 0.6;
  pointer-events: none;
}

.workspace {
  display: grid;
  grid-template-columns: 320px minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

.list {
  list-style: none;
  padding: 0;
  margin: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.item {
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 56px;
  padding: 8px 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg);
  cursor: pointer;
}

.item.is-selected,
.item.is-selected:hover {
  border-color: var(--accent);
  background: var(--bg-soft);
}

.file {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 0;
  border: none;
  background: none;
  color: inherit;
  text-align: left;
}

.file__name,
.file__meta {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.file__name {
  font-size: 14px;
  font-weight: 500;
}

.file__meta {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--fg-muted);
  font-size: 12px;
}

.file__sep {
  color: var(--fg-subtle);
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

.item__actions {
  display: flex;
  flex: none;
  align-items: center;
  gap: 4px;
}

.icon-btn {
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  padding: 0;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--fg-muted);
  transition: border-color var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease),
    color var(--dur-fast) var(--ease);
}

.icon-btn:hover:not(:disabled) {
  border-color: var(--border);
  background: var(--bg-hover);
  color: var(--fg);
}

.icon-btn.danger:hover:not(:disabled) {
  border-color: color-mix(in srgb, var(--danger) 45%, var(--border));
  background: var(--danger-soft);
  color: var(--danger);
}

.icon-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.icon-btn svg {
  width: 16px;
  height: 16px;
}

.is-spinning {
  animation: spin 0.8s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

@media (prefers-reduced-motion: reduce) {
  .is-spinning {
    animation: none;
  }
}

.preview {
  display: flex;
  flex-direction: column;
  min-height: 520px;
  overflow: hidden;
}

.preview__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding: 16px 20px;
  border-bottom: 1px solid var(--border);
}

.preview__head-main {
  min-width: 0;
}

.preview__head h2 {
  margin: 0;
  overflow: hidden;
  font-size: 16px;
  font-weight: 500;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.preview__head p {
  margin: 4px 0 0;
  color: var(--fg-muted);
  font-size: 12px;
}

.preview__body {
  flex: 1;
  overflow: auto;
  padding: 20px 24px;
  background: var(--bg);
}

.preview-empty {
  display: grid;
  place-items: center;
  min-height: 520px;
  padding: 24px;
  color: var(--fg-muted);
}

@media (max-width: 720px) {
  .workspace {
    grid-template-columns: 1fr;
  }

  .preview,
  .preview-empty {
    min-height: 320px;
  }
}
</style>
