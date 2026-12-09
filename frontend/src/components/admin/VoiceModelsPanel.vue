<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { instanceSettingApi } from '../../api/admin'
import type { SttModel, TtsModel } from '../../types/admin'

const ttsModels = ref<TtsModel[]>([])
const sttModels = ref<SttModel[]>([])
const loading = ref(false)
const savingTts = ref(false)
const savingStt = ref(false)
const error = ref('')
const notice = ref('')

function newTtsModel(): TtsModel {
  return {
    id: 'cosyvoice2',
    name: 'CosyVoice2 中文语音',
    baseUrl: 'https://api.siliconflow.cn/v1',
    apiKey: '',
    model: 'FunAudioLLM/CosyVoice2-0.5B',
    voice: 'FunAudioLLM/CosyVoice2-0.5B:alex',
    enabled: true,
  }
}

function newSttModel(): SttModel {
  return {
    id: 'sensevoice-small',
    name: 'SenseVoice Small',
    baseUrl: 'https://api.siliconflow.cn/v1',
    apiKey: '',
    model: 'FunAudioLLM/SenseVoiceSmall',
    enabled: true,
  }
}

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const [tts, stt] = await Promise.all([
      instanceSettingApi.ttsModels(),
      instanceSettingApi.sttModels(),
    ])
    ttsModels.value = tts
    sttModels.value = stt
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '语音模型列表加载失败'
  } finally {
    loading.value = false
  }
}

async function save(which: 'TTS' | 'STT'): Promise<void> {
  if (which === 'TTS' ? savingTts.value : savingStt.value) return
  if (which === 'TTS') savingTts.value = true
  else savingStt.value = true
  error.value = ''
  notice.value = ''
  try {
    if (which === 'TTS') {
      ttsModels.value = await instanceSettingApi.updateTtsModels(ttsModels.value)
      notice.value = 'TTS 语音模型已保存，问答页语音合成立即生效'
    } else {
      sttModels.value = await instanceSettingApi.updateSttModels(sttModels.value)
      notice.value = 'STT 语音模型已保存，问答页语音输入立即生效'
    }
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '语音模型保存失败'
  } finally {
    if (which === 'TTS') savingTts.value = false
    else savingStt.value = false
  }
}

// ---- TTS 试听：按当前表单内容合成固定文本，不需要先保存 ----
const testingIndex = ref<number | null>(null)
const playingIndex = ref<number | null>(null)
const ttsError = ref('')
let audio: HTMLAudioElement | null = null
let audioUrl: string | null = null

function releaseAudio(): void {
  if (audio !== null) {
    audio.pause()
    audio.src = ''
    audio = null
  }
  if (audioUrl !== null) {
    URL.revokeObjectURL(audioUrl)
    audioUrl = null
  }
  playingIndex.value = null
}

async function testTts(index: number): Promise<void> {
  const model = ttsModels.value[index]
  if (model === undefined) return
  if (playingIndex.value === index) {
    releaseAudio()
    return
  }
  if (testingIndex.value !== null) return
  releaseAudio()
  ttsError.value = ''
  testingIndex.value = index
  try {
    const blob = await instanceSettingApi.testTts(model)
    audioUrl = URL.createObjectURL(blob)
    audio = new Audio(audioUrl)
    audio.onended = releaseAudio
    audio.onerror = () => {
      releaseAudio()
      ttsError.value = '语音播放失败，请重试'
    }
    await audio.play()
    playingIndex.value = index
  } catch (caught) {
    releaseAudio()
    ttsError.value = caught instanceof Error ? caught.message : 'TTS 试听失败'
  } finally {
    testingIndex.value = null
  }
}

function removeTts(index: number): void {
  if (playingIndex.value === index) releaseAudio()
  ttsModels.value.splice(index, 1)
}

function removeStt(index: number): void {
  sttModels.value.splice(index, 1)
}

onMounted(() => void load())
onBeforeUnmount(releaseAudio)
</script>

<template>
  <div class="voice-page">
    <p v-if="error !== ''" class="form-error">{{ error }}</p>
    <p v-if="notice !== ''" class="voice-notice">{{ notice }}</p>
    <p v-if="loading" class="muted">加载语音模型中…</p>

    <!-- TTS 语音合成：每行可直接试听，无需先保存 -->
    <div class="card">
      <div class="card__head">
        <div>
          <h2 class="card__title">TTS 语音合成</h2>
          <span class="card__hint">用于语音播报；试听会按当前表单内容合成，无需先保存</span>
        </div>
        <button class="btn btn-ghost btn-sm" type="button" @click="ttsModels.push(newTtsModel())">
          新增 TTS
        </button>
      </div>
      <div class="card__body form-stack">
        <p v-if="!loading && ttsModels.length === 0" class="voice-empty">
          还没有 TTS 模型，点右上角「新增 TTS」添加。
        </p>
        <div v-for="(entry, index) in ttsModels" :key="`tts-${index}`" class="voice-row">
          <div class="voice-row__head">
            <span class="voice-row__title">模型 {{ index + 1 }}</span>
            <button
              type="button"
              class="switch"
              :class="{ 'is-on': entry.enabled }"
              role="switch"
              :aria-checked="entry.enabled"
              :aria-label="`启用 TTS 模型 ${index + 1}`"
              @click="entry.enabled = !entry.enabled"
            >
              <span class="switch__dot" />
            </button>
            <span class="voice-row__state">{{ entry.enabled ? '已启用' : '已停用' }}</span>
            <div class="spacer" />
            <button
              class="btn btn-ghost btn-sm"
              type="button"
              :disabled="testingIndex !== null && testingIndex !== index"
              @click="testTts(index)"
            >
              {{ testingIndex === index ? '合成中…' : playingIndex === index ? '停止试听' : '测试试听' }}
            </button>
            <button class="btn btn-ghost btn-sm danger" type="button" @click="removeTts(index)">删除</button>
          </div>
          <div class="voice-row__grid">
            <label class="field">
              <span>显示名称</span>
              <input v-model="entry.name" class="control" type="text" placeholder="例如 CosyVoice2 中文语音" />
            </label>
            <label class="field">
              <span>模型标识 ID</span>
              <input v-model="entry.id" class="control" type="text" placeholder="例如 cosyvoice2" />
            </label>
            <label class="field">
              <span>API Base URL</span>
              <input v-model="entry.baseUrl" class="control" type="text" placeholder="例如 https://api.siliconflow.cn/v1" />
            </label>
            <label class="field">
              <span>API Key</span>
              <input v-model="entry.apiKey" class="control" type="password" placeholder="sk-…" autocomplete="off" />
            </label>
            <label class="field">
              <span>模型名称</span>
              <input v-model="entry.model" class="control" type="text" placeholder="例如 FunAudioLLM/CosyVoice2-0.5B" />
            </label>
            <label class="field">
              <span>音色 Voice</span>
              <input v-model="entry.voice" class="control" type="text" placeholder="留空使用模型默认音色" />
            </label>
          </div>
        </div>
        <p v-if="ttsError !== ''" class="form-error">{{ ttsError }}</p>
      </div>
      <div class="card__foot">
        <span class="card__hint">保存后问答页「刷新模型」即可使用新配置</span>
        <div class="spacer" />
        <button class="btn btn-primary btn-sm" type="button" :disabled="savingTts || loading" @click="save('TTS')">
          {{ savingTts ? '保存中…' : '保存 TTS 模型' }}
        </button>
      </div>
    </div>

    <!-- STT 语音转文字 -->
    <div class="card">
      <div class="card__head">
        <div>
          <h2 class="card__title">STT 语音转文字</h2>
          <span class="card__hint">用于麦克风语音输入；保存后问答页录音转写立即生效</span>
        </div>
        <button class="btn btn-ghost btn-sm" type="button" @click="sttModels.push(newSttModel())">
          新增 STT
        </button>
      </div>
      <div class="card__body form-stack">
        <p v-if="!loading && sttModels.length === 0" class="voice-empty">
          还没有 STT 模型，点右上角「新增 STT」添加。
        </p>
        <div v-for="(entry, index) in sttModels" :key="`stt-${index}`" class="voice-row">
          <div class="voice-row__head">
            <span class="voice-row__title">模型 {{ index + 1 }}</span>
            <button
              type="button"
              class="switch"
              :class="{ 'is-on': entry.enabled }"
              role="switch"
              :aria-checked="entry.enabled"
              :aria-label="`启用 STT 模型 ${index + 1}`"
              @click="entry.enabled = !entry.enabled"
            >
              <span class="switch__dot" />
            </button>
            <span class="voice-row__state">{{ entry.enabled ? '已启用' : '已停用' }}</span>
            <div class="spacer" />
            <button class="btn btn-ghost btn-sm danger" type="button" @click="removeStt(index)">删除</button>
          </div>
          <div class="voice-row__grid">
            <label class="field">
              <span>显示名称</span>
              <input v-model="entry.name" class="control" type="text" placeholder="例如 SenseVoice Small" />
            </label>
            <label class="field">
              <span>模型标识 ID</span>
              <input v-model="entry.id" class="control" type="text" placeholder="例如 sensevoice-small" />
            </label>
            <label class="field">
              <span>API Base URL</span>
              <input v-model="entry.baseUrl" class="control" type="text" placeholder="例如 https://api.siliconflow.cn/v1" />
            </label>
            <label class="field">
              <span>API Key</span>
              <input v-model="entry.apiKey" class="control" type="password" placeholder="sk-…" autocomplete="off" />
            </label>
            <label class="field">
              <span>模型名称</span>
              <input v-model="entry.model" class="control" type="text" placeholder="例如 FunAudioLLM/SenseVoiceSmall" />
            </label>
          </div>
        </div>
      </div>
      <div class="card__foot">
        <span class="card__hint">可维护多条，启用后按顺序取第一条可用配置</span>
        <div class="spacer" />
        <button class="btn btn-primary btn-sm" type="button" :disabled="savingStt || loading" @click="save('STT')">
          {{ savingStt ? '保存中…' : '保存 STT 模型' }}
        </button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.voice-page {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}

.voice-notice {
  margin: 0;
  padding: 10px 14px;
  border: 1px solid color-mix(in srgb, var(--success) 24%, transparent);
  border-radius: var(--radius);
  background: var(--success-soft);
  color: var(--success);
  font-size: 13px;
}

.form-stack {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
}

.voice-empty {
  margin: 0;
  padding: var(--space-4) 0;
  color: var(--fg-subtle);
  font-size: 13px;
}

.voice-row {
  padding: var(--space-3) var(--space-4);
  border: 1px solid var(--border);
  border-radius: var(--radius-lg);
  background: var(--bg-sunken);
}

.voice-row__head {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  margin-bottom: var(--space-3);
}

.voice-row__title {
  font-size: 13px;
  font-weight: 600;
}

.voice-row__state {
  color: var(--fg-muted);
  font-size: 12px;
}

.voice-row__grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-3) var(--space-4);
}

/* 与访问策略页一致的开关外观（组件内样式不继承父级 scoped 规则） */
.switch {
  flex: none;
  width: 38px;
  height: 22px;
  padding: 2px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-pill);
  background: var(--bg-soft);
  cursor: pointer;
  transition: background-color var(--dur) var(--ease), border-color var(--dur) var(--ease);
}

.switch__dot {
  display: block;
  width: 16px;
  height: 16px;
  border-radius: 50%;
  background: var(--bg);
  box-shadow: var(--shadow-xs);
  transition: transform var(--dur) var(--ease);
}

.switch.is-on {
  border-color: var(--accent);
  background: var(--accent);
}

.switch.is-on .switch__dot {
  transform: translateX(16px);
}

@media (max-width: 1000px) {
  .voice-row__grid {
    grid-template-columns: 1fr;
  }
}
</style>
