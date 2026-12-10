<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { chatApi } from '../../api/chat'
import type { ChatModelOption } from '../../types/chat'

const props = withDefaults(defineProps<{
  question: string
  modelId: string | null
  models: ChatModelOption[]
  disabled?: boolean
  modelsLoading?: boolean
  enhancing?: boolean
  placeholder?: string
}>(), {
  disabled: false,
  modelsLoading: false,
  enhancing: false,
  placeholder: '输入问题，Enter 发送，Shift+Enter 换行',
})

const emit = defineEmits<{
  'update:question': [value: string]
  'update:modelId': [value: string | null]
  submit: [question: string]
  refreshModels: []
  enhance: []
}>()

function onInput(event: Event): void {
  emit('update:question', (event.target as HTMLTextAreaElement).value)
}

function send(): void {
  const text = props.question.trim()
  if (props.disabled || text === '') return
  emit('submit', text)
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key !== 'Enter' || event.shiftKey) return
  event.preventDefault()
  send()
}

// ---- chat 模型下拉：自定义面板，避免浏览器原生列表与页面风格不一致 ----
const modelOpen = ref(false)
const modelWrap = ref<HTMLElement | null>(null)
const activeIndex = ref(-1)

const selectedModel = computed(() =>
  props.models.find((model) => model.id === props.modelId) ?? null)

/** 清单来自远端 API；页面加载时会自动选中首项，这里如实显示当前选择。 */
const currentModelName = computed(() =>
  selectedModel.value?.name ?? props.models[0]?.name ?? '默认模型')

function toggleModelPanel(): void {
  if (props.disabled || props.modelsLoading) return
  modelOpen.value = !modelOpen.value
  activeIndex.value = modelOpen.value ? Math.max(0, props.models.findIndex((m) => m.id === props.modelId)) : -1
}

function closeModelPanel(): void {
  modelOpen.value = false
  activeIndex.value = -1
}

function selectModel(model: ChatModelOption): void {
  emit('update:modelId', model.id)
  closeModelPanel()
}

function onModelKeydown(event: KeyboardEvent): void {
  if (!modelOpen.value) {
    if (event.key === 'ArrowDown' || event.key === 'Enter') {
      event.preventDefault()
      toggleModelPanel()
    }
    return
  }
  if (event.key === 'Escape') {
    event.preventDefault()
    closeModelPanel()
    return
  }
  if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
    event.preventDefault()
    const total = props.models.length
    if (total === 0) return
    const step = event.key === 'ArrowDown' ? 1 : -1
    activeIndex.value = (activeIndex.value + step + total) % total
    return
  }
  if (event.key === 'Enter' && activeIndex.value >= 0) {
    event.preventDefault()
    const model = props.models[activeIndex.value]
    if (model !== undefined) selectModel(model)
  }
}

function onDocumentPointerDown(event: MouseEvent): void {
  if (!modelOpen.value) return
  const target = event.target as Node | null
  if (target !== null && modelWrap.value?.contains(target) === true) return
  closeModelPanel()
}

onMounted(() => document.addEventListener('mousedown', onDocumentPointerDown))

// 语音输入：浏览器录音 -> 上传后端转写 -> 回填输入框
const recording = ref(false)
const transcribing = ref(false)
const voiceError = ref('')
const elapsed = ref(0)
let recorder: MediaRecorder | null = null
let stream: MediaStream | null = null
let chunks: Blob[] = []
let ticker: ReturnType<typeof setInterval> | null = null

const voiceTitle = computed(() => {
  if (transcribing.value) return '正在转写…'
  if (recording.value) return `录音中 ${elapsed.value}s，点击结束并转写`
  return '语音输入'
})

function preferredMimeType(): string | undefined {
  if (typeof MediaRecorder === 'undefined' || typeof MediaRecorder.isTypeSupported !== 'function') {
    return undefined
  }
  return ['audio/webm;codecs=opus', 'audio/webm', 'audio/mp4'].find((type) =>
    MediaRecorder.isTypeSupported(type),
  )
}

function releaseStream(): void {
  stream?.getTracks().forEach((track) => track.stop())
  stream = null
}

function stopTicker(): void {
  if (ticker !== null) {
    clearInterval(ticker)
    ticker = null
  }
}

async function startRecording(): Promise<void> {
  voiceError.value = ''
  if (typeof navigator === 'undefined' || !navigator.mediaDevices?.getUserMedia
    || typeof MediaRecorder === 'undefined') {
    voiceError.value = '当前浏览器不支持语音输入，请使用 Chrome 或 Edge'
    return
  }
  try {
    stream = await navigator.mediaDevices.getUserMedia({ audio: true })
  } catch {
    voiceError.value = '无法访问麦克风，请检查浏览器权限'
    return
  }
  chunks = []
  const mimeType = preferredMimeType()
  try {
    recorder = new MediaRecorder(stream, mimeType ? { mimeType } : undefined)
  } catch {
    releaseStream()
    voiceError.value = '录音启动失败，请重试'
    return
  }
  recorder.ondataavailable = (event) => {
    if (event.data.size > 0) chunks.push(event.data)
  }
  recorder.onstop = () => {
    void finishRecording()
  }
  recorder.start()
  recording.value = true
  elapsed.value = 0
  const startedAt = Date.now()
  ticker = setInterval(() => {
    elapsed.value = Math.floor((Date.now() - startedAt) / 1000)
  }, 500)
}

function stopRecording(): void {
  stopTicker()
  recording.value = false
  if (recorder && recorder.state !== 'inactive') recorder.stop()
}

async function finishRecording(): Promise<void> {
  releaseStream()
  recorder = null
  if (chunks.length === 0) {
    voiceError.value = '没有录到声音，请重试'
    return
  }
  const mimeType = chunks[0]?.type || 'audio/webm'
  const audio = new Blob(chunks, { type: mimeType })
  const extension = mimeType.includes('mp4') ? 'm4a' : 'webm'
  transcribing.value = true
  voiceError.value = ''
  try {
    const result = await chatApi.transcribe(audio, `voice-${Date.now()}.${extension}`)
    const text = result.text?.trim() ?? ''
    if (text === '') {
      voiceError.value = '没有识别到文字，请再说一次'
      return
    }
    const previous = props.question.trim()
    emit('update:question', previous === '' ? text : `${previous}${text}`)
  } catch (caught) {
    voiceError.value = caught instanceof Error ? caught.message : '语音识别失败'
  } finally {
    transcribing.value = false
  }
}

function toggleRecording(): void {
  if (props.disabled || transcribing.value) return
  if (recording.value) stopRecording()
  else void startRecording()
}

onBeforeUnmount(() => {
  document.removeEventListener('mousedown', onDocumentPointerDown)
  stopTicker()
  if (recorder && recorder.state !== 'inactive') {
    recorder.onstop = null
    recorder.stop()
  }
  recorder = null
  releaseStream()
})
</script>

<template>
  <div class="composer">
    <div class="composer__box">
      <textarea
        :value="question"
        class="composer__input"
        rows="5"
        :placeholder="placeholder"
        :disabled="disabled"
        @input="onInput"
        @keydown="onKeydown"
      />

      <div class="composer__bar">
        <div class="composer__tools">
          <!-- chat 模型选择：清单来自远端 API 的 /models，选中项决定提问使用的模型 -->
          <div ref="modelWrap" class="composer__model" @keydown="onModelKeydown">
            <button
              class="composer__model-btn"
              type="button"
              :disabled="disabled || modelsLoading"
              :aria-expanded="modelOpen"
              aria-haspopup="listbox"
              :title="`当前 chat 模型（来自远端 API）：${currentModelName}`"
              @click="toggleModelPanel"
            >
              <span class="composer__model-name">{{ currentModelName }}</span>
              <svg
                class="composer__chevron"
                :class="{ 'is-open': modelOpen }"
                viewBox="0 0 24 24"
                aria-hidden="true"
              >
                <path d="M6 9l6 6 6-6" fill="none" stroke="currentColor" stroke-width="2"
                  stroke-linecap="round" stroke-linejoin="round" />
              </svg>
            </button>

            <div v-if="modelOpen" class="composer__menu" role="listbox" aria-label="chat 模型">
              <button
                v-for="(model, index) in models"
                :key="model.id"
                class="composer__option"
                :class="{
                  'is-selected': model.id === (modelId ?? models[0]?.id),
                  'is-active': index === activeIndex,
                }"
                type="button"
                role="option"
                :aria-selected="model.id === (modelId ?? models[0]?.id)"
                @click="selectModel(model)"
              >
                <span class="composer__option-name">{{ model.name }}</span>
                <svg
                  v-if="model.id === (modelId ?? models[0]?.id)"
                  class="composer__check"
                  viewBox="0 0 24 24"
                  aria-hidden="true"
                >
                  <path d="M20 6 9 17l-5-5" fill="none" stroke="currentColor" stroke-width="2"
                    stroke-linecap="round" stroke-linejoin="round" />
                </svg>
              </button>
              <p v-if="models.length === 0" class="composer__menu-empty">
                未从远端 API 获取到可用模型，请检查「设置 · 模型配置」里的 Base URL / API Key，或点下方刷新重试。
              </p>
              <div class="composer__menu-foot">
                <button
                  class="composer__menu-refresh"
                  type="button"
                  title="重新向远端 API 请求模型列表"
                  :disabled="modelsLoading"
                  @click.stop="emit('refreshModels')"
                >
                  <svg class="composer__refresh" :class="{ 'composer__spin': modelsLoading }"
                    viewBox="0 0 24 24" aria-hidden="true">
                    <path d="M21 12a9 9 0 1 1-6.22-8.56" fill="none" stroke="currentColor"
                      stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
                    <path d="M21 3v6h-6" fill="none" stroke="currentColor" stroke-width="2"
                      stroke-linecap="round" stroke-linejoin="round" />
                  </svg>
                  {{ modelsLoading ? '刷新中…' : '刷新模型' }}
                </button>
              </div>
            </div>
          </div>

          <!-- 增强提示词：闪光 -->
          <button
            class="composer__icon"
            type="button"
            :disabled="disabled || enhancing || question.trim() === ''"
            title="用当前 chat 模型把输入改写为更清晰的提示词"
            @click="emit('enhance')"
          >
            <svg class="composer__sparkle" :class="{ 'composer__spin': enhancing }"
              viewBox="0 0 24 24" aria-hidden="true">
              <path d="M12 3l1.7 5.3L19 10l-5.3 1.7L12 17l-1.7-5.3L5 10l5.3-1.7L12 3Z"
                fill="none" stroke="currentColor" stroke-width="1.8"
                stroke-linecap="round" stroke-linejoin="round" />
              <path d="M18.5 15l.7 2.3 2.3.7-2.3.7-.7 2.3-.7-2.3-2.3-.7 2.3-.7.7-2.3Z"
                fill="none" stroke="currentColor" stroke-width="1.4"
                stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </button>

          <!-- 语音输入：麦克风 -->
          <button
            class="composer__icon"
            :class="{ 'composer__icon--recording': recording }"
            type="button"
            :disabled="disabled || transcribing"
            :title="voiceTitle"
            @click="toggleRecording"
          >
            <span v-if="transcribing" class="composer__mini-spin" aria-hidden="true" />
            <svg v-else viewBox="0 0 24 24" aria-hidden="true">
              <rect x="9" y="2" width="6" height="12" rx="3" fill="none" stroke="currentColor"
                stroke-width="2" />
              <path d="M5 10a7 7 0 0 0 14 0" fill="none" stroke="currentColor"
                stroke-width="2" stroke-linecap="round" />
              <path d="M12 17v5" fill="none" stroke="currentColor"
                stroke-width="2" stroke-linecap="round" />
            </svg>
            <span v-if="recording" class="composer__timer">{{ elapsed }}s</span>
          </button>
        </div>

        <!-- 发送：纸飞机（三角形 + 底部折角） -->
        <button
          class="composer__send"
          type="button"
          :disabled="disabled || question.trim() === ''"
          :title="disabled ? '发送中…' : '发送'"
          @click="send"
        >
          <span v-if="disabled" class="composer__send-spin" aria-hidden="true" />
          <svg v-else viewBox="0 0 24 24" aria-hidden="true">
            <path d="M21.5 2.5 2.8 10.2c-.9.4-.9 1.7 0 2.1l7.1 3 3 7.1c.4.9 1.7.9 2.1 0L21.9 4.9c.4-.9-.5-1.8-1.4-1.4Z"
              fill="none" stroke="currentColor" stroke-width="1.8"
              stroke-linecap="round" stroke-linejoin="round" />
            <path d="M21.5 2.5 9.9 15.3" fill="none" stroke="currentColor" stroke-width="1.8"
              stroke-linecap="round" stroke-linejoin="round" />
          </svg>
        </button>
      </div>
    </div>

    <p v-if="voiceError" class="composer__hint">{{ voiceError }}</p>
  </div>
</template>

<style scoped>
.composer {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}

/* 输入框整体做成一张卡片，按钮组叠在框内、垂直居中靠右 */
.composer__box {
  position: relative;
  border: 1px solid var(--border);
  border-radius: var(--radius-lg);
  background: var(--bg);
  box-shadow: var(--shadow-xs);
  transition: border-color var(--dur) var(--ease), box-shadow var(--dur) var(--ease);
}
.composer__box:focus-within {
  border-color: var(--accent);
  box-shadow: var(--ring);
}

.composer__input {
  width: 100%;
  box-sizing: border-box;
  resize: vertical;
  /* 默认给 5 行左右的输入空间，用户仍可继续向下拖拽拉高 */
  min-height: 160px;
  /* 右侧留出模型下拉、功能图标与发送按钮组宽度，避免文字被遮挡 */
  padding: var(--space-3) 300px var(--space-3) var(--space-4);
  border: 0;
  border-radius: var(--radius-lg);
  background: transparent;
  color: var(--fg);
  font-family: inherit;
  font-size: 14px;
  line-height: 1.6;
  outline: none;
}
.composer__input::placeholder {
  color: var(--fg-subtle);
}

/* 绝对定位到输入框内右侧，垂直居中，横向依次排列 */
.composer__bar {
  position: absolute;
  right: var(--space-3);
  top: 50%;
  transform: translateY(-50%);
  display: flex;
  align-items: center;
  gap: var(--space-1);
}
.composer__tools {
  display: flex;
  align-items: center;
  gap: var(--space-1);
  min-width: 0;
}

/* chat 模型下拉 */
.composer__model {
  position: relative;
  min-width: 0;
}
.composer__model-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 180px;
  height: 30px;
  padding: 0 8px 0 12px;
  border: 1px solid transparent;
  border-radius: var(--radius-pill);
  background: var(--bg-soft);
  color: var(--fg-muted);
  font-family: inherit;
  font-size: 12px;
  cursor: pointer;
  transition: background var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease);
}
.composer__model-btn:hover:not(:disabled) {
  background: var(--bg-hover);
  color: var(--fg);
}
.composer__model-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.composer__model-btn:focus-visible {
  outline: none;
  border-color: var(--accent);
  box-shadow: var(--ring);
}
.composer__model-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.composer__chevron {
  flex: none;
  width: 14px;
  height: 14px;
  color: var(--fg-subtle);
  transition: transform var(--dur-fast) var(--ease);
}
.composer__chevron.is-open {
  transform: rotate(180deg);
}

/* 下拉面板：与卡片同一套圆角/描边/阴影 */
.composer__menu {
  position: absolute;
  right: 0;
  bottom: calc(100% + 8px);
  z-index: 30;
  width: 240px;
  padding: 6px;
  border: 1px solid var(--border);
  border-radius: var(--radius-lg);
  background: var(--bg);
  box-shadow: var(--shadow-lg);
}
.composer__option {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
  padding: 8px 10px;
  border: 0;
  border-radius: var(--radius);
  background: transparent;
  color: var(--fg);
  font-family: inherit;
  font-size: 13px;
  text-align: left;
  cursor: pointer;
}
.composer__option:hover,
.composer__option.is-active {
  background: var(--bg-hover);
}
.composer__option.is-selected {
  color: var(--accent);
}
.composer__option-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.composer__check {
  flex: none;
  width: 16px;
  height: 16px;
}
.composer__menu-empty {
  margin: 0;
  padding: 10px;
  color: var(--fg-subtle);
  font-size: 12px;
  line-height: 1.6;
}
.composer__menu-foot {
  margin-top: 4px;
  padding-top: 6px;
  border-top: 1px solid var(--border);
}
.composer__menu-refresh {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  width: 100%;
  padding: 6px 10px;
  border: 0;
  border-radius: var(--radius);
  background: transparent;
  color: var(--fg-muted);
  font-family: inherit;
  font-size: 12px;
  text-align: left;
  cursor: pointer;
}
.composer__menu-refresh:hover:not(:disabled) {
  background: var(--bg-soft);
  color: var(--fg);
}
.composer__menu-refresh:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.composer__menu-refresh svg {
  flex: none;
  width: 14px;
  height: 14px;
}

/* 圆形图标按钮 */
.composer__icon {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  padding: 0;
  border: 0;
  border-radius: var(--radius-pill);
  background: transparent;
  color: var(--fg-muted);
  cursor: pointer;
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.composer__icon svg,
.composer__mini-spin {
  width: 17px;
  height: 17px;
}
.composer__icon:hover:not(:disabled) {
  background: var(--bg-hover);
  color: var(--accent);
}
.composer__icon:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}
.composer__icon--recording {
  color: var(--danger);
  background: var(--danger-soft);
}
.composer__timer {
  position: absolute;
  right: -2px;
  bottom: -8px;
  padding: 0 4px;
  border-radius: var(--radius-pill);
  background: var(--danger);
  color: #fff;
  font-size: 9px;
  line-height: 14px;
}

/* 发送按钮：圆形 + 纸飞机 */
.composer__send {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: 0 0 auto;
  width: 34px;
  height: 34px;
  padding: 0;
  border: 0;
  border-radius: var(--radius-pill);
  background: var(--accent);
  color: var(--accent-fg);
  cursor: pointer;
  transition: background var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}
.composer__send svg {
  width: 18px;
  height: 18px;
  transform: translate(-1px, 1px);
}
.composer__send:hover:not(:disabled) {
  background: var(--accent-hover);
  transform: translateY(-1px);
}
.composer__send:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

/* 加载指示 */
.composer__spin,
.composer__send-spin,
.composer__mini-spin {
  animation: composer-spin 0.9s linear infinite;
}
.composer__mini-spin,
.composer__send-spin {
  display: inline-block;
  width: 16px;
  height: 16px;
  border: 2px solid currentColor;
  border-right-color: transparent;
  border-radius: var(--radius-pill);
}
@keyframes composer-spin {
  to { transform: rotate(360deg); }
}

/* 宽度不足时把按钮组收到底部，避免模型下拉挤压输入文字。 */
@media (max-width: 1100px) {
  .composer__bar {
    top: auto;
    right: var(--space-2);
    bottom: var(--space-2);
    transform: none;
  }
  .composer__tools {
    max-width: calc(100% - 48px);
  }
  .composer__input {
    /* 窄屏时按钮组移到底部，额外留出 48px 避免压住输入文字 */
    min-height: 176px;
    padding: var(--space-3) var(--space-4) 48px;
  }
}

/* 语音错误提示条 */
.composer__hint {
  margin: 0;
  padding: var(--space-2) var(--space-3);
  border: 1px solid color-mix(in srgb, var(--danger) 24%, transparent);
  border-radius: var(--radius);
  background: var(--danger-soft);
  color: var(--danger);
  font-size: 12px;
}
</style>
