<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { noteApi } from '../../api/note'
import MarkdownRenderer from '../markdown/MarkdownRenderer.vue'
import type { NoteAiSuggestion, SectionPreference } from '../../types/note'
import { toPlainSummary } from '../../utils/markdown'
import { extractHeadings, sectionPath } from '../../utils/markdownSections'

const props = defineProps<{
  title: string
  content: string
  noteId: number | null
}>()

const emit = defineEmits<{
  (e: 'insert-suggestion', suggestion: NoteAiSuggestion): void
}>()

const AI_DEBOUNCE_MS = 1500
const MIN_QUERY_LENGTH = 4
const MAX_AI_CONTENT_LENGTH = 1500
const AI_COUNT = 5
const PREVIEW_LENGTH = 70

const suggestions = ref<NoteAiSuggestion[]>([])
const loading = ref(false)
const error = ref('')
const activeSuggestion = ref<NoteAiSuggestion | null>(null)
const preferences = ref<SectionPreference[]>([])
let debounceTimer: ReturnType<typeof setTimeout> | undefined
let controller: AbortController | null = null
let requestSeq = 0

const MAX_PREFERENCE_ROWS = 3
const preferenceText = computed(() =>
  preferences.value.slice(0, MAX_PREFERENCE_ROWS)
    .map((item) => `${item.section}（${item.insertCount} 次）`)
    .join('、'),
)

const ready = computed(() => `${props.title.trim()}${props.content.trim()}`.length >= MIN_QUERY_LENGTH)
const stateText = computed(() => {
  if (!ready.value) return '等待输入'
  if (loading.value) return '正在分析…'
  if (error.value !== '') return '暂不可用'
  return suggestions.value.length > 0 ? '刚刚更新' : '实时'
})
const reasonText = computed(() => {
  const currentTitle = props.title.trim()
  if (currentTitle === '') return '根据当前笔记，实时推荐可添加或改写的内容'
  const shortTitle = currentTitle.length > 20 ? `${currentTitle.slice(0, 20)}…` : currentTitle
  return `因为你正在写「${shortTitle}」`
})

function clearSuggestions(): void {
  if (debounceTimer !== undefined) {
    clearTimeout(debounceTimer)
    debounceTimer = undefined
  }
  controller?.abort()
  controller = null
  requestSeq += 1
  suggestions.value = []
  error.value = ''
  loading.value = false
  activeSuggestion.value = null
}

function scheduleAi(): void {
  clearSuggestions()
  if (!ready.value) return
  loading.value = true
  debounceTimer = setTimeout(() => {
    debounceTimer = undefined
    void fetchSuggestions(requestSeq)
  }, AI_DEBOUNCE_MS)
}

async function fetchSuggestions(seq: number): Promise<void> {
  const currentController = new AbortController()
  controller = currentController
  loading.value = true
  error.value = ''
  try {
    const result = await noteApi.aiSuggestions(
      {
        noteId: props.noteId,
        title: props.title.slice(0, 255),
        content: props.content.slice(0, MAX_AI_CONTENT_LENGTH),
        count: AI_COUNT,
        headings: extractHeadings(props.content).slice(0, 60),
      },
      currentController.signal,
    )
    if (seq !== requestSeq) return
    suggestions.value = Array.isArray(result)
      ? result.filter((item) => item !== null && typeof item.text === 'string' && item.text.trim() !== '')
      : []
    if (suggestions.value.length === 0) {
      error.value = '没有返回可用建议'
    }
  } catch (caught) {
    if (seq !== requestSeq) return
    if (caught instanceof DOMException && caught.name === 'AbortError') return
    suggestions.value = []
    error.value = '推荐暂时不可用'
  } finally {
    if (seq === requestSeq) loading.value = false
  }
}

function refreshAi(): void {
  if (!ready.value || loading.value) return
  void trackFeedback('REFRESH', null)
  clearSuggestions()
  loading.value = true
  void fetchSuggestions(requestSeq)
}

/** 行为采集：旁路调用，失败静默，绝不影响推荐主流程；返回 Promise 便于需要时等待写入完成。 */
async function trackFeedback(action: 'VIEWED' | 'INSERTED' | 'REFRESH', suggestion: NoteAiSuggestion | null): Promise<void> {
  try {
    await noteApi.recommendationFeedback({
      noteId: props.noteId,
      section: suggestion?.section?.trim() ?? '',
      suggestionText: (suggestion?.text ?? '').slice(0, 500),
      action,
    })
  } catch {
    // 采集失败无需提示用户
  }
}

async function loadPreferences(): Promise<void> {
  try {
    preferences.value = await noteApi.recommendationPreferenceSummary()
  } catch {
    preferences.value = []
  }
}

function previewText(text: string): string {
  return toPlainSummary(text, PREVIEW_LENGTH)
}

function targetLabel(suggestion: NoteAiSuggestion | null): string {
  const section = suggestion?.section?.trim() ?? ''
  return section === '' ? '笔记末尾' : sectionPath(props.content, section)
}

function openSuggestion(suggestion: NoteAiSuggestion): void {
  void trackFeedback('VIEWED', suggestion)
  activeSuggestion.value = suggestion
}

function closeSuggestion(): void {
  activeSuggestion.value = null
}

async function insertSuggestion(suggestion: NoteAiSuggestion): Promise<void> {
  // 先把建议插入正文，再等待行为上报完成，避免“偏好汇总”查询早于 INSERTED 写入。
  emit('insert-suggestion', suggestion)
  await trackFeedback('INSERTED', suggestion)
  await loadPreferences()
}

function insertActiveSuggestion(): void {
  if (activeSuggestion.value === null) return
  void insertSuggestion(activeSuggestion.value)
  closeSuggestion()
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape' && activeSuggestion.value !== null) {
    closeSuggestion()
  }
}

onMounted(() => {
  window.addEventListener('keydown', onKeydown)
  void loadPreferences()
})
watch(() => [props.title, props.content, props.noteId], scheduleAi, { immediate: true })

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
  clearSuggestions()
})
</script>

<template>
  <aside class="recommend" aria-label="实时推荐">
    <header class="recommend-head">
      <div class="recommend-title">实时推荐</div>
      <span class="recommend-state" :class="{ 'recommend-state--loading': loading }">
        <span class="recommend-dot" aria-hidden="true" />
        {{ stateText }}
      </span>
    </header>
    <p class="recommend-hint">{{ reasonText }}</p>
    <p v-if="preferenceText !== ''" class="recommend-pref">
      插入偏好（用于下次推荐）：{{ preferenceText }}
    </p>

    <section class="recommend-section">
      <h3 class="recommend-section-title">笔记灵感</h3>
      <div class="recommend-scroll">
        <p v-if="!ready" class="recommend-empty">继续写一点内容，实时为你推荐可以添加或改写的片段</p>
        <template v-else>
          <p v-if="loading && suggestions.length === 0" class="recommend-empty">
            正在根据当前笔记生成推荐…
          </p>
          <p v-else-if="error !== ''" class="recommend-empty recommend-empty--error">{{ error }}</p>
          <div v-if="suggestions.length > 0" class="ai-list">
            <article
              v-for="(suggestion, index) in suggestions"
              :key="`${index}-${suggestion.text}`"
              class="ai-item"
              title="点击查看完整推荐内容"
              @click="openSuggestion(suggestion)"
            >
              <button
                class="ai-preview ai-preview--expandable"
                type="button"
                aria-label="查看完整推荐内容"
                @click.stop="openSuggestion(suggestion)"
              >
                {{ previewText(suggestion.text) }}
              </button>
              <div class="ai-item-footer">
                <span class="ai-target" :title="`建议放入：${targetLabel(suggestion)}`">
                  建议放入：{{ targetLabel(suggestion) }}
                </span>
                <button class="btn btn-sm btn-ghost" type="button" @click.stop="insertSuggestion(suggestion)">
                  添加
                </button>
              </div>
            </article>
          </div>
        </template>
      </div>
      <template v-if="ready">
        <div v-if="suggestions.length > 0 || error !== ''" class="ai-actions">
          <button
            v-if="suggestions.length > 0"
            class="btn btn-sm btn-ghost"
            type="button"
            :disabled="loading"
            @click="refreshAi"
          >
            {{ loading ? '正在更新…' : '换一批' }}
          </button>
          <button
            v-if="error !== ''"
            class="btn btn-sm btn-ghost"
            type="button"
            :disabled="loading"
            @click="refreshAi"
          >
            再试一次
          </button>
        </div>
        <p v-if="suggestions.length > 0" class="ai-note">点击内容可查看完整推荐；生成内容仅供参考，请按需修改</p>
      </template>
    </section>

    <Teleport to="body">
      <div v-if="activeSuggestion !== null" class="recommend-modal-backdrop" @click.self="closeSuggestion">
        <section class="recommend-modal" role="dialog" aria-modal="true" aria-label="完整笔记灵感">
          <header class="recommend-modal-head">
            <strong>笔记灵感</strong>
            <button class="recommend-modal-close" type="button" aria-label="关闭" @click="closeSuggestion">
              ×
            </button>
          </header>
          <p class="recommend-modal-target">建议放入：{{ targetLabel(activeSuggestion) }}</p>
          <div class="recommend-modal-body">
            <MarkdownRenderer :content="activeSuggestion.text" />
          </div>
          <footer class="recommend-modal-foot">
            <button class="btn" type="button" @click="closeSuggestion">关闭</button>
            <button class="btn btn-primary" type="button" @click="insertActiveSuggestion">
              添加到「{{ targetLabel(activeSuggestion) }}」
            </button>
          </footer>
        </section>
      </div>
    </Teleport>
  </aside>
</template>

<style scoped>
.recommend {
  display: flex;
  flex-direction: column;
  gap: 12px;
  height: auto;
  max-height: 60vh;
  min-height: 320px;
  padding: 12px;
  overflow: hidden;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg);
}

.recommend-head,
.recommend-hint,
.recommend-pref,
.recommend-section-title,
.ai-actions,
.ai-note {
  flex-shrink: 0;
}

.recommend-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.recommend-title {
  font-size: 14px;
  font-weight: 600;
}

.recommend-state {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--fg-muted);
  font-size: 12px;
  white-space: nowrap;
}

.recommend-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--success);
}

.recommend-state--loading .recommend-dot {
  animation: recommend-pulse 1s ease-in-out infinite;
}

@keyframes recommend-pulse {
  0%, 100% { opacity: 0.35; }
  50% { opacity: 1; }
}

.recommend-hint {
  margin: 0;
  color: var(--fg-muted);
  font-size: 12px;
  line-height: 1.5;
}

.recommend-pref {
  margin: 0;
  color: var(--accent);
  font-size: 11px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.recommend-section {
  display: flex;
  flex: 1 1 auto;
  flex-direction: column;
  gap: 8px;
  min-height: 0;
}

.recommend-scroll {
  display: flex;
  flex: 1 1 auto;
  flex-direction: column;
  gap: 8px;
  min-height: 0;
  overflow-y: auto;
  padding-right: 2px;
}

.recommend-section-title {
  margin: 0;
  color: var(--fg-muted);
  font-size: 12px;
  font-weight: 600;
}

.recommend-empty {
  padding: 20px 8px;
  color: var(--fg-muted);
  font-size: 13px;
  line-height: 1.6;
  text-align: center;
}

.recommend-empty--error {
  color: var(--danger);
}

.ai-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.ai-item {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 8px;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg-soft);
  color: var(--fg);
  font-size: 12px;
  line-height: 1.55;
  cursor: pointer;
}

.ai-item:hover {
  border-color: var(--accent);
}

.ai-preview {
  margin: 0;
  color: var(--fg);
  font-size: 12px;
  line-height: 1.55;
}

.ai-preview--expandable {
  display: block;
  width: 100%;
  padding: 0;
  border: 0;
  background: transparent;
  font: inherit;
  text-align: left;
  cursor: pointer;
}

.ai-preview--expandable:hover {
  color: var(--accent);
}

.ai-item-footer {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}

.ai-target {
  min-width: 0;
  color: var(--fg-subtle);
  font-size: 11px;
  line-height: 1.4;
  overflow-wrap: anywhere;
}

.ai-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.ai-note {
  margin: 0;
  color: var(--fg-subtle);
  font-size: 11px;
}

.recommend-modal-backdrop {
  position: fixed;
  z-index: 1000;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
  background: rgba(31, 27, 22, 0.42);
}

.recommend-modal {
  width: min(560px, 100%);
  max-height: 82vh;
  padding: 18px;
  overflow-y: auto;
  border: 1px solid var(--border);
  border-radius: var(--radius-lg);
  background: var(--bg);
  box-shadow: var(--shadow-lg);
}

.recommend-modal-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  font-size: 15px;
}

.recommend-modal-close {
  padding: 0 4px;
  border: 0;
  background: transparent;
  color: var(--fg-muted);
  font-size: 22px;
  line-height: 1;
  cursor: pointer;
}

.recommend-modal-target {
  margin: 8px 0 0;
  color: var(--fg-muted);
  font-size: 12px;
  line-height: 1.5;
}

.recommend-modal-body {
  margin-top: 12px;
  padding: 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg-soft);
  font-size: 13px;
}

.recommend-modal-foot {
  display: flex;
  justify-content: flex-end;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 16px;
}

@media (max-width: 1200px) {
  .recommend {
    max-height: 420px;
  }
}
</style>
