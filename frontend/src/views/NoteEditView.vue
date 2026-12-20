<!-- 笔记--前端：Markdown 编辑、自动保存、AI 推荐与笔记行为反馈。 -->
<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import MarkdownRenderer from '../components/markdown/MarkdownRenderer.vue'
import AiRecommendationSidebar from '../components/note/AiRecommendationSidebar.vue'
import { useNotesStore } from '../stores/notes'
import type { NoteAiSuggestion } from '../types/note'
import { appendParagraph, hasUnclosedCodeFence, insertParagraphIntoSection } from '../utils/markdownSections'

const props = defineProps<{ id?: string }>()

const notes = useNotesStore()
const route = useRoute()
const router = useRouter()

const title = ref('')
const content = ref('')
const initialTitle = ref('')
const initialContent = ref('')
const error = ref('')
const saved = ref(false)
const loading = ref(false)
const saving = ref(false)
const loadFailed = ref(false)
const editorRef = ref<HTMLTextAreaElement | null>(null)
const titleRef = ref<HTMLInputElement | null>(null)
const previewRef = ref<HTMLDivElement | null>(null)
let loadSeq = 0

const id = computed(() => {
  if (props.id === undefined) return null
  const parsed = Number(props.id)
  return Number.isInteger(parsed) && parsed > 0 ? parsed : null
})

const isNew = computed(() => props.id === undefined)
const invalidId = computed(() => !isNew.value && id.value === null)
const editingDisabled = computed(() => loading.value || saving.value || loadFailed.value || invalidId.value)
const isDirty = computed(() => title.value !== initialTitle.value || content.value !== initialContent.value)
const highlightKeyword = computed(() => {
  const value = route.query.highlight
  return typeof value === 'string' ? value.trim() : ''
})

watch(() => props.id, () => { void loadNote() }, { immediate: true })
watch([title, content], () => { saved.value = false })
watch(highlightKeyword, (keyword) => {
  if (keyword !== '' && !loading.value) void nextTick(jumpToHighlight)
})
onBeforeUnmount(() => { loadSeq += 1 })

async function loadNote(): Promise<void> {
  const seq = ++loadSeq
  error.value = ''
  saved.value = false
  saving.value = false
  loadFailed.value = false
  title.value = ''
  content.value = ''
  initialTitle.value = ''
  initialContent.value = ''
  if (isNew.value) {
    loading.value = false
    return
  }
  if (invalidId.value) {
    loading.value = false
    error.value = '笔记地址无效'
    return
  }
  loading.value = true
  try {
    const note = await notes.fetchOne(id.value as number)
    if (seq !== loadSeq) return
    title.value = note.title
    content.value = note.content
    initialTitle.value = note.title
    initialContent.value = note.content
  } catch (caught) {
    if (seq !== loadSeq) return
    loadFailed.value = true
    error.value = caught instanceof Error ? caught.message : '笔记加载失败'
  } finally {
    if (seq === loadSeq) loading.value = false
  }
  if (seq !== loadSeq || error.value !== '') return
  await nextTick()
  jumpToHighlight()
}

async function save(): Promise<void> {
  if (editingDisabled.value) return
  const seq = loadSeq
  const targetId = props.id
  const payload = { title: title.value, content: content.value }
  saving.value = true
  error.value = ''
  saved.value = false
  try {
    const wasNew = isNew.value
    const note = await notes.save(id.value, payload)
    if (seq !== loadSeq || targetId !== props.id) return
    initialTitle.value = payload.title
    initialContent.value = payload.content
    if (wasNew) {
      await router.replace({ name: 'note-edit', params: { id: String(note.id) } })
    } else {
      saved.value = !isDirty.value
    }
  } catch (caught) {
    if (seq !== loadSeq || targetId !== props.id) return
    error.value = caught instanceof Error ? caught.message : '保存失败'
  } finally {
    if (seq === loadSeq && targetId === props.id) saving.value = false
  }
}

/** 从搜索结果进入时定位到关键词：优先正文，其次标题；没有匹配就保持原样。 */
function jumpToHighlight(): void {
  const keyword = highlightKeyword.value
  if (keyword === '') return
  const needle = keyword.toLowerCase()
  const contentIndex = content.value.toLowerCase().indexOf(needle)
  if (contentIndex >= 0) {
    const editor = editorRef.value
    if (editor === null) return
    if (document.activeElement === editor) editor.blur()
    editor.setSelectionRange(contentIndex, contentIndex + keyword.length)
    editor.focus()
    scrollPreviewToKeyword(needle)
    return
  }
  const titleIndex = title.value.toLowerCase().indexOf(needle)
  const titleInput = titleRef.value
  if (titleIndex >= 0 && titleInput !== null) {
    titleInput.focus()
    titleInput.setSelectionRange(titleIndex, titleIndex + keyword.length)
  }
}

/** 同步把预览区滚动到第一个命中文本的位置；只滚动，不改 Markdown 渲染结果。 */
function scrollPreviewToKeyword(needle: string): void {
  const root = previewRef.value
  if (root === null) return
  const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT)
  let node = walker.nextNode()
  while (node !== null) {
    if ((node.textContent ?? '').toLowerCase().includes(needle)) {
      node.parentElement?.scrollIntoView({ block: 'center' })
      return
    }
    node = walker.nextNode()
  }
}

function insertSuggestion(suggestion: NoteAiSuggestion, complete: (inserted: boolean) => void): void {
  const text = suggestion.text.trim()
  if (text === '') {
    complete(false)
    return
  }
  const base = content.value
  const section = suggestion.section?.trim() ?? ''
  const sectionResult = section === '' ? null : insertParagraphIntoSection(base, section, text)
  if (sectionResult === null && hasUnclosedCodeFence(base)) {
    window.alert('当前笔记里有未闭合的代码块，推荐内容无法安全插入。请先在代码块末尾补上结束标记 ```，或者在代码块前面的小节添加。')
    complete(false)
    return
  }
  const result = sectionResult ?? appendParagraph(base, text)
  content.value = result.content
  saved.value = false
  complete(true)
  const cursor = result.cursor
  void nextTick(() => {
    const editor = editorRef.value
    if (editor === null) return
    // 先定位光标再聚焦：直接 focus() 会先把 textarea 滚回上次光标位置（通常是文末），
    // 之后再 setSelectionRange 并不会把滚动位置带回新增内容处。
    if (document.activeElement === editor) editor.blur()
    editor.setSelectionRange(cursor, cursor)
    editor.focus()
  })
}

function goBack(): void {
  if (isDirty.value && !window.confirm('当前笔记尚未保存，确定返回列表吗？')) return
  void router.push({ name: 'notes' })
}
</script>

<template>
  <section class="page">
    <header class="head">
      <input v-model="title" ref="titleRef" class="title" type="text" maxlength="255" placeholder="标题" :disabled="editingDisabled" />
      <div class="head-actions">
        <span v-if="saved" class="muted">已保存</span>
        <button class="btn" type="button" @click="goBack">返回列表</button>
        <button class="btn btn-primary" type="button" :disabled="editingDisabled" @click="save">
          {{ saving ? '保存中…' : '保存' }}
        </button>
      </div>
    </header>

    <p v-if="error !== ''" class="form-error">{{ error }}</p>
    <p v-if="loading" class="muted">加载中…</p>

    <div v-show="!loading" class="panes">
      <div class="pane">
        <label class="pane-label" for="note-content">Markdown</label>
        <textarea
          id="note-content"
          ref="editorRef"
          v-model="content"
          class="editor"
          :disabled="editingDisabled"
          spellcheck="false"
          placeholder="支持 Markdown 语法，右侧实时预览"
        />
      </div>
      <div class="pane">
        <span class="pane-label">预览</span>
        <div ref="previewRef" class="preview">
          <MarkdownRenderer v-if="content.trim() !== ''" :content="content" />
          <p v-else class="muted">暂无内容</p>
        </div>
      </div>
      <div class="pane recommendation-pane">
        <span class="pane-label" aria-hidden="true">&nbsp;</span>
        <AiRecommendationSidebar
          v-if="!editingDisabled"
          :title="title"
          :content="content"
          :note-id="id"
          @insert-suggestion="insertSuggestion"
        />
      </div>
    </div>

    <p class="muted hint">正文渲染已关闭原生 HTML，粘贴的 HTML 片段会按纯文本展示。</p>
  </section>
</template>

<style scoped>
.page {
  max-width: 1500px;
  margin: 0 auto;
}

.head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 16px;
}

.title {
  flex: 1;
  min-width: 0;
  padding: 8px 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg);
  color: var(--fg);
  font-size: 18px;
  font-weight: 600;
  outline: none;
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}

.title:focus {
  border-color: var(--accent);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--accent) 16%, transparent);
}

.head-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.panes {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) 280px;
  gap: 16px;
  align-items: start;
}

@media (max-width: 1200px) {
  .panes {
    grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  }

  .recommendation-pane {
    grid-column: 1 / -1;
  }

  .recommendation-pane > .pane-label {
    display: none;
  }
}

@media (max-width: 900px) {
  .panes {
    grid-template-columns: 1fr;
  }
}

.pane {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}

.pane-label {
  color: var(--fg-muted);
  font-size: 13px;
}

.editor,
.preview {
  height: 60vh;
  min-height: 320px;
  padding: 12px 14px;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg);
  overflow-y: auto;
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}

.editor {
  resize: vertical;
  font-family: ui-monospace, "SFMono-Regular", Consolas, monospace;
  line-height: 1.7;
  outline: none;
}

.editor:focus {
  border-color: var(--accent);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--accent) 16%, transparent);
}

.muted {
  color: var(--fg-muted);
}

.hint {
  margin-top: 12px;
  font-size: 13px;
}
@media (max-width: 640px) {
  .head-actions { width: 100%; justify-content: flex-end; }
  .editor, .preview { height: 48vh; min-height: 260px; }
}
</style>
