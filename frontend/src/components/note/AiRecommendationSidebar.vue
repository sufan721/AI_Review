<script setup lang="ts">
// Vue 组合式 API
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
// 笔记接口封装（AI 建议、推荐反馈、偏好查询）
import { noteApi } from '../../api/note'
// Markdown 渲染组件（弹窗内展示完整建议）
import MarkdownRenderer from '../markdown/MarkdownRenderer.vue'
// AI 建议与小节偏好类型
import type { NoteAiSuggestion, SectionPreference } from '../../types/note'
// Markdown 转纯文本摘要工具
import { toPlainSummary } from '../../utils/markdown'
// 提取标题、计算小节路径工具
import { extractHeadings, sectionPath } from '../../utils/markdownSections'

// 组件属性：当前笔记的标题、正文与 id
const props = defineProps<{
  title: string            // 笔记标题
  content: string          // 笔记正文
  noteId: number | null    // 笔记 id（新建未保存为 null）
}>()

// 组件事件：把建议插入正文
const emit = defineEmits<{
  (e: 'insert-suggestion', suggestion: NoteAiSuggestion, complete: (inserted: boolean) => void): void
}>()

// 常量：AI 请求防抖毫秒数
const AI_DEBOUNCE_MS = 1500
// 常量：最短触发长度
const MIN_QUERY_LENGTH = 4
// 常量：参与生成的正文最大长度
const MAX_AI_CONTENT_LENGTH = 1500
// 常量：每次请求建议条数
const AI_COUNT = 5
// 常量：预览文本长度
const PREVIEW_LENGTH = 70

// 建议列表状态
const suggestions = ref<NoteAiSuggestion[]>([])
// 加载态
const loading = ref(false)
// 错误信息
const error = ref('')
// 当前展开查看的完整建议
const activeSuggestion = ref<NoteAiSuggestion | null>(null)
// 插入偏好列表
const preferences = ref<SectionPreference[]>([])
// 防抖定时器句柄
let debounceTimer: ReturnType<typeof setTimeout> | undefined
// 用于取消进行中请求的控制器
let controller: AbortController | null = null
// 请求序号：用于丢弃过期响应
let requestSeq = 0

// 偏好展示行数上限
const MAX_PREFERENCE_ROWS = 3
// 偏好文字：最多展示前 3 个小节及次数，用“、”连接
const preferenceText = computed(() =>
  preferences.value.slice(0, MAX_PREFERENCE_ROWS)
    .map((item) => `${item.section}（${item.insertCount} 次）`)
    .join('、'),
)

// 是否已满足触发长度（标题+正文去空格后长度达标）
const ready = computed(() => `${props.title.trim()}${props.content.trim()}`.length >= MIN_QUERY_LENGTH)
// 侧栏状态文案
const stateText = computed(() => {
  if (!ready.value) return '等待输入'
  if (loading.value) return '正在分析…'
  if (error.value !== '') return '暂不可用'
  return suggestions.value.length > 0 ? '刚刚更新' : '实时'
})
// 侧栏提示文案：基于当前标题动态生成
const reasonText = computed(() => {
  const currentTitle = props.title.trim()
  // 无标题时给通用引导
  if (currentTitle === '') return '根据当前笔记，实时推荐可添加或改写的内容'
  // 标题过长截断
  const shortTitle = currentTitle.length > 20 ? `${currentTitle.slice(0, 20)}…` : currentTitle
  return `因为你正在写「${shortTitle}」`
})

// 清空建议与进行中的请求状态
function clearSuggestions(): void {
  // 清掉防抖定时器
  if (debounceTimer !== undefined) {
    clearTimeout(debounceTimer)
    debounceTimer = undefined
  }
  // 中止进行中的请求
  controller?.abort()
  controller = null
  // 序号自增，让旧请求结果失效
  requestSeq += 1
  suggestions.value = []
  error.value = ''
  loading.value = false
  activeSuggestion.value = null
}

// 排程一次 AI 请求：先清空，再防抖后触发
function scheduleAi(): void {
  clearSuggestions()
  // 内容太短不请求
  if (!ready.value) return
  loading.value = true
  // 防抖后真正发起请求
  debounceTimer = setTimeout(() => {
    debounceTimer = undefined
    void fetchSuggestions(requestSeq)
  }, AI_DEBOUNCE_MS)
}

// 拉取 AI 建议
async function fetchSuggestions(seq: number): Promise<void> {
  // 为本次请求创建可中止的控制器
  const currentController = new AbortController()
  controller = currentController
  loading.value = true
  error.value = ''
  try {
    // 调用后端 AI 建议接口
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
    // 序号已过期则丢弃本次结果
    if (seq !== requestSeq) return
    // 过滤出有效的建议（文本非空）
    suggestions.value = Array.isArray(result)
      ? result.filter((item) => item !== null && typeof item.text === 'string' && item.text.trim() !== '')
      : []
    // 没有有效建议时提示
    if (suggestions.value.length === 0) {
      error.value = '没有返回可用建议'
    }
  } catch (caught) {
    // 序号过期则忽略
    if (seq !== requestSeq) return
    // 主动取消不当作错误
    if (caught instanceof DOMException && caught.name === 'AbortError') return
    suggestions.value = []
    error.value = '推荐暂时不可用'
  } finally {
    // 只有最新请求才关闭加载态
    if (seq === requestSeq) loading.value = false
  }
}

// 笔记推荐--前端：记录展示、浏览、插入和刷新行为，供偏好统计与实时推荐使用。
// 换一批：上报 REFRESH 行为后重新请求
function refreshAi(): void {
  // 未就绪或正在加载则不处理
  if (!ready.value || loading.value) return
  // 旁路上报“换一批”行为
  void trackFeedback('REFRESH', null)
  clearSuggestions()
  loading.value = true
  void fetchSuggestions(requestSeq)
}

/** 行为采集：旁路调用，失败静默，绝不影响推荐主流程；返回 Promise 便于需要时等待写入完成。 */
async function trackFeedback(action: 'VIEWED' | 'INSERTED' | 'REFRESH', suggestion: NoteAiSuggestion | null): Promise<void> {
  try {
    // 上报推荐行为（小节与建议片段截断）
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

// 加载插入偏好
async function loadPreferences(): Promise<void> {
  try {
    preferences.value = await noteApi.recommendationPreferenceSummary()
  } catch {
    // 失败置空，不影响主流程
    preferences.value = []
  }
}

// 生成建议预览文本（Markdown 转纯文本并截断）
function previewText(text: string): string {
  return toPlainSummary(text, PREVIEW_LENGTH)
}

// 建议的目标小节标签：空小节显示「笔记末尾」，否则显示小节路径
function targetLabel(suggestion: NoteAiSuggestion | null): string {
  const section = suggestion?.section?.trim() ?? ''
  return section === '' ? '笔记末尾' : sectionPath(props.content, section)
}

// 打开建议详情弹窗（并上报查看行为）
function openSuggestion(suggestion: NoteAiSuggestion): void {
  void trackFeedback('VIEWED', suggestion)
  activeSuggestion.value = suggestion
}

// 关闭建议详情弹窗
function closeSuggestion(): void {
  activeSuggestion.value = null
}

// 只有编辑器确认插入成功后才记录行为并刷新偏好。
function insertSuggestion(suggestion: NoteAiSuggestion): boolean {
  let inserted = false
  emit('insert-suggestion', suggestion, (result) => { inserted = result })
  if (inserted) {
    void trackFeedback('INSERTED', suggestion).then(loadPreferences)
  }
  return inserted
}

// 插入当前展开的建议
function insertActiveSuggestion(): void {
  // 没有展开项则返回
  if (activeSuggestion.value === null) return
  if (insertSuggestion(activeSuggestion.value)) closeSuggestion()
}

// 键盘监听：Esc 关闭弹窗
function onKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape' && activeSuggestion.value !== null) {
    closeSuggestion()
  }
}

// 挂载：注册键盘监听并加载偏好
onMounted(() => {
  window.addEventListener('keydown', onKeydown)
  void loadPreferences()
})

// 标题/正文/笔记 id 变化时重新排程 AI 请求（立即执行一次）
watch(() => [props.title, props.content, props.noteId], scheduleAi, { immediate: true })

// 卸载：移除键盘监听并清理
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
  clearSuggestions()
})
</script>

<template>
  <!-- 侧栏容器 -->
  <aside class="recommend" aria-label="实时推荐">
    <!-- 头部：标题 + 状态点 -->
    <header class="recommend-head">
      <div class="recommend-title">实时推荐</div>
      <span class="recommend-state" :class="{ 'recommend-state--loading': loading }">
        <!-- 状态小圆点 -->
        <span class="recommend-dot" aria-hidden="true" />
        {{ stateText }}
      </span>
    </header>
    <!-- 提示文案 -->
    <p class="recommend-hint">{{ reasonText }}</p>
    <!-- 插入偏好（有数据才显示） -->
    <p v-if="preferenceText !== ''" class="recommend-pref">
      插入偏好（用于下次推荐）：{{ preferenceText }}
    </p>

    <section class="recommend-section">
      <h3 class="recommend-section-title">笔记灵感</h3>
      <!-- 可滚动建议区 -->
      <div class="recommend-scroll">
        <!-- 内容不足提示 -->
        <p v-if="!ready" class="recommend-empty">继续写一点内容，实时为你推荐可以添加或改写的片段</p>
        <template v-else>
          <!-- 加载中且暂无建议 -->
          <p v-if="loading && suggestions.length === 0" class="recommend-empty">
            正在根据当前笔记生成推荐…
          </p>
          <!-- 错误提示 -->
          <p v-else-if="error !== ''" class="recommend-empty recommend-empty--error">{{ error }}</p>
          <!-- 建议列表 -->
          <div v-if="suggestions.length > 0" class="ai-list">
            <article
              v-for="(suggestion, index) in suggestions"
              :key="`${index}-${suggestion.text}`"
              class="ai-item"
              title="点击查看完整推荐内容"
              @click="openSuggestion(suggestion)"
            >
              <!-- 预览按钮：点击展开完整内容 -->
              <button
                class="ai-preview ai-preview--expandable"
                type="button"
                aria-label="查看完整推荐内容"
                @click.stop="openSuggestion(suggestion)"
              >
                {{ previewText(suggestion.text) }}
              </button>
              <!-- 底部：目标小节 + 添加按钮 -->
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
      <!-- 就绪时显示操作区 -->
      <template v-if="ready">
        <div v-if="suggestions.length > 0 || error !== ''" class="ai-actions">
          <!-- 换一批按钮 -->
          <button
            v-if="suggestions.length > 0"
            class="btn btn-sm btn-ghost"
            type="button"
            :disabled="loading"
            @click="refreshAi"
          >
            {{ loading ? '正在更新…' : '换一批' }}
          </button>
          <!-- 出错时显示再试一次 -->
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
        <!-- 说明文字 -->
        <p v-if="suggestions.length > 0" class="ai-note">点击内容可查看完整推荐；生成内容仅供参考，请按需修改</p>
      </template>
    </section>

    <!-- 完整建议弹窗：Teleport 到 body 避免被父容器裁剪 -->
    <Teleport to="body">
      <div v-if="activeSuggestion !== null" class="recommend-modal-backdrop" @click.self="closeSuggestion">
        <section class="recommend-modal" role="dialog" aria-modal="true" aria-label="完整笔记灵感">
          <header class="recommend-modal-head">
            <strong>笔记灵感</strong>
            <button class="recommend-modal-close" type="button" aria-label="关闭" @click="closeSuggestion">
              ×
            </button>
          </header>
          <!-- 目标小节 -->
          <p class="recommend-modal-target">建议放入：{{ targetLabel(activeSuggestion) }}</p>
          <!-- 完整建议正文（Markdown 渲染） -->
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
/* 侧栏根：纵向布局，限高滚动 */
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

/* 这些块在滚动时不被压缩 */
.recommend-head,
.recommend-hint,
.recommend-pref,
.recommend-section-title,
.ai-actions,
.ai-note {
  flex-shrink: 0;
}

/* 头部：标题与状态分居两侧 */
.recommend-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

/* 侧栏标题 */
.recommend-title {
  font-size: 14px;
  font-weight: 600;
}

/* 状态文字 */
.recommend-state {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--fg-muted);
  font-size: 12px;
  white-space: nowrap;
}

/* 状态圆点：绿色 */
.recommend-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--success);
}

/* 加载态圆点呼吸动画 */
.recommend-state--loading .recommend-dot {
  animation: recommend-pulse 1s ease-in-out infinite;
}

/* 呼吸关键帧 */
@keyframes recommend-pulse {
  0%, 100% { opacity: 0.35; }
  50% { opacity: 1; }
}

/* 提示文案 */
.recommend-hint {
  margin: 0;
  color: var(--fg-muted);
  font-size: 12px;
  line-height: 1.5;
}

/* 插入偏好文案 */
.recommend-pref {
  margin: 0;
  color: var(--accent);
  font-size: 11px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

/* 建议区：纵向布局，可压缩 */
.recommend-section {
  display: flex;
  flex: 1 1 auto;
  flex-direction: column;
  gap: 8px;
  min-height: 0;
}

/* 建议滚动区 */
.recommend-scroll {
  display: flex;
  flex: 1 1 auto;
  flex-direction: column;
  gap: 8px;
  min-height: 0;
  overflow-y: auto;
  padding-right: 2px;
}

/* 小节标题 */
.recommend-section-title {
  margin: 0;
  color: var(--fg-muted);
  font-size: 12px;
  font-weight: 600;
}

/* 空态提示 */
.recommend-empty {
  padding: 20px 8px;
  color: var(--fg-muted);
  font-size: 13px;
  line-height: 1.6;
  text-align: center;
}

/* 错误态空提示 */
.recommend-empty--error {
  color: var(--danger);
}

/* 建议列表 */
.ai-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

/* 单条建议卡片 */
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

/* 建议卡片悬停 */
.ai-item:hover {
  border-color: var(--accent);
}

/* 建议预览 */
.ai-preview {
  margin: 0;
  color: var(--fg);
  font-size: 12px;
  line-height: 1.55;
}

/* 可展开的预览按钮：透明按钮样式 */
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

/* 预览悬停 */
.ai-preview--expandable:hover {
  color: var(--accent);
}

/* 建议底部：目标与添加按钮分居两侧 */
.ai-item-footer {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}

/* 目标小节文字 */
.ai-target {
  min-width: 0;
  color: var(--fg-subtle);
  font-size: 11px;
  line-height: 1.4;
  overflow-wrap: anywhere;
}

/* 操作区（换一批/再试一次） */
.ai-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

/* 说明文字 */
.ai-note {
  margin: 0;
  color: var(--fg-subtle);
  font-size: 11px;
}

/* 弹窗遮罩 */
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

/* 弹窗主体 */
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

/* 弹窗头部 */
.recommend-modal-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  font-size: 15px;
}

/* 弹窗关闭按钮 */
.recommend-modal-close {
  padding: 0 4px;
  border: 0;
  background: transparent;
  color: var(--fg-muted);
  font-size: 22px;
  line-height: 1;
  cursor: pointer;
}

/* 弹窗目标小节文字 */
.recommend-modal-target {
  margin: 8px 0 0;
  color: var(--fg-muted);
  font-size: 12px;
  line-height: 1.5;
}

/* 弹窗正文区 */
.recommend-modal-body {
  margin-top: 12px;
  padding: 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg-soft);
  font-size: 13px;
}

/* 弹窗底部按钮区 */
.recommend-modal-foot {
  display: flex;
  justify-content: flex-end;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 16px;
}

/* 窄屏下侧栏高度收敛 */
@media (max-width: 1200px) {
  .recommend {
    max-height: 420px;
  }
}
</style>
