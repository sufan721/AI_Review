<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, toRaw, watch } from 'vue'
import { useKnowledgeBasesStore } from '../../stores/knowledgeBases'
import type { ScopedResource, SelectedScope } from '../../types/chat'
import { mergeScopeIntoPicker, pickerStateFromScope, type PickerMode } from '../../utils/chat'

const props = defineProps<{ knowledgeBaseId?: number; modelValue: SelectedScope }>()
const emit = defineEmits<{ 'update:modelValue': [scope: SelectedScope] }>()

const kbStore = useKnowledgeBasesStore()
const initial = pickerStateFromScope(props.modelValue, props.knowledgeBaseId ?? null)
const mode = ref<PickerMode>(initial.mode)
const selectedKbId = ref<number | null>(initial.knowledgeBaseId)
const selectedResources = ref<ScopedResource[]>(initial.resources)
let loadedKbId: number | null = initial.knowledgeBaseId
/** 最近一次由本组件 emit 的范围对象引用，用于识别父组件回显，避免把自身变更误判为会话切换。 */
let lastEmittedScope: SelectedScope | null = null

/* ===== 级联弹出层状态 ===== */
type Step = 'mode' | 'kb' | 'resource'
const panelOpen = ref(false)
const step = ref<Step>('mode')

const indexedResources = computed(() => kbStore.resources.filter((item) => item.indexStatus === 'INDEXED'))
const selectedKbName = computed(
  () => kbStore.list.find((item) => item.id === selectedKbId.value)?.name ?? null,
)
const hasScope = computed(() =>
  mode.value === 'kb' ? selectedKbId.value !== null : selectedResources.value.length > 0,
)
const summary = computed(() => {
  if (mode.value === 'kb') {
    return selectedKbId.value === null
      ? { title: '问答范围', detail: '未选择，直接聊天' }
      : { title: '整个知识库', detail: selectedKbName.value ?? '已选知识库' }
  }
  return selectedResources.value.length === 0
    ? { title: '指定资料', detail: '未选择资料' }
    : { title: '指定资料', detail: `已选 ${selectedResources.value.length} 项资料` }
})

/**
 * 范围变化时同步显示状态，只同步内部 ref、不回写 emit，避免与父组件 persistScope 形成循环。
 * 两类来源需要区分：
 * 1. 本组件 emit 后的父组件回显（引用等于 lastEmittedScope）——用 mergeScopeIntoPicker
 *    保留「资料所属知识库」这一 UI 状态。指定资料模式下选库/取消勾选会发出空范围，
 *    若按硬重置处理会把刚选的库清掉，表现为"选了知识库没反应"。
 * 2. 切换会话等外部变更——用 pickerStateFromScope 硬重置，避免残留上一个会话的选中态。
 *
 * 注意：props.modelValue 经父组件 ref 包装后是 reactive 代理，比较时必须 toRaw 还原，
 * 否则与自身 emit 的原始对象引用永远不等，会把自身回显误判为会话切换。
 */
watch(
  () => props.modelValue,
  (scope) => {
    const isSelfEcho = toRaw(scope) === lastEmittedScope
    const next = isSelfEcho
      ? mergeScopeIntoPicker(scope, {
          mode: mode.value,
          knowledgeBaseId: selectedKbId.value,
          resources: selectedResources.value,
        })
      : pickerStateFromScope(scope, selectedKbId.value)
    mode.value = next.mode
    selectedKbId.value = next.knowledgeBaseId
    selectedResources.value = next.resources
    if (next.knowledgeBaseId !== null && next.knowledgeBaseId !== loadedKbId) {
      loadedKbId = next.knowledgeBaseId
      void loadResources(next.knowledgeBaseId)
    }
    // 面板开关与范围同步彻底解耦：这里绝不碰 panelOpen。
    // 会话切换时由父组件换 key 重建组件来收起面板；级联选择过程中范围回写
    // （含自身 emit 回显）都必须保持面板展开，否则下一级列表会被立刻关掉。
  },
)

function emitScope(): void {
  const scope: SelectedScope =
    mode.value === 'kb'
      ? selectedKbId.value === null
        ? {}
        : { knowledgeBaseId: selectedKbId.value }
      : selectedResources.value.length === 0
        ? {}
        : { resourceIds: [...selectedResources.value] }
  lastEmittedScope = scope
  emit('update:modelValue', scope)
}

function onModeChange(next: 'kb' | 'resources'): void {
  if (mode.value === next) return
  mode.value = next
  if (next === 'resources' && selectedResources.value.length === 0 && selectedKbId.value !== null) {
    loadedKbId = selectedKbId.value
    void loadResources(selectedKbId.value)
  }
  // 仅在切回「整个知识库」且已选定知识库时提交范围。
  // 切到「指定资料」但还没勾选资料时不能回写空范围，否则会清掉已选知识库、让提问退回普通聊天。
  if (next === 'kb' && selectedKbId.value !== null) {
    emitScope()
  }
}

function onKbChange(): void {
  selectedResources.value = []
  loadedKbId = selectedKbId.value
  if (selectedKbId.value === null) {
    emitScope()
    return
  }
  void loadResources(selectedKbId.value)
  emitScope()
}

async function loadResources(id: number): Promise<void> {
  try {
    await kbStore.fetchResources(id)
  } catch {
    // 资源列表加载失败时保留空列表，错误由问答页统一提示
  }
}

function toggleResource(resourceType: 'NOTE' | 'DOCUMENT', resourceId: number): void {
  const index = selectedResources.value.findIndex(
    (item) => item.resourceType === resourceType && item.resourceId === resourceId,
  )
  if (index >= 0) selectedResources.value.splice(index, 1)
  else selectedResources.value.push({ resourceType, resourceId })
  emitScope()
}

function isSelected(resourceType: 'NOTE' | 'DOCUMENT', resourceId: number): boolean {
  return selectedResources.value.some(
    (item) => item.resourceType === resourceType && item.resourceId === resourceId,
  )
}

watch(
  () => props.knowledgeBaseId,
  (id) => {
    if (id === undefined) return
    mode.value = 'kb'
    selectedKbId.value = id
    emitScope()
  },
)

/* ===== 级联交互 ===== */
function openPanel(): void {
  if (panelOpen.value) {
    panelOpen.value = false
    return
  }
  // 已有选择时直接定位到最后一层，方便修改；否则从模式选择开始。
  if (mode.value === 'kb' && selectedKbId.value !== null) step.value = 'kb'
  else if (mode.value === 'resources' && selectedKbId.value !== null) step.value = 'resource'
  else step.value = 'mode'
  panelOpen.value = true
}

function closePanel(): void {
  panelOpen.value = false
}

function pickMode(next: 'kb' | 'resources'): void {
  onModeChange(next)
  // 指定资料模式若已有选中的知识库，直接进入资料列表；否则先选库。
  if (next === 'resources' && selectedKbId.value !== null) {
    if (loadedKbId !== selectedKbId.value) {
      loadedKbId = selectedKbId.value
      void loadResources(selectedKbId.value)
    }
    step.value = 'resource'
  } else {
    step.value = 'kb'
  }
}

function selectKb(id: number): void {
  selectedKbId.value = id
  onKbChange()
  if (mode.value === 'kb') closePanel()
  else step.value = 'resource'
}

function clearScope(): void {
  mode.value = 'resources'
  selectedKbId.value = null
  selectedResources.value = []
  loadedKbId = null
  emitScope()
  closePanel()
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape') closePanel()
}

onMounted(() => {
  document.addEventListener('keydown', onKeydown)
})

onBeforeUnmount(() => {
  document.removeEventListener('keydown', onKeydown)
})

onMounted(async () => {
  try {
    await kbStore.fetchList()
  } catch {
    // 知识库列表加载失败不阻塞页面，用户仍可看到空态
  }
  if (selectedKbId.value !== null) await loadResources(selectedKbId.value)
})
</script>

<template>
  <section class="scope">
    <button
      type="button"
      class="scope__trigger"
      :class="{ 'scope__trigger--active': hasScope, 'scope__trigger--open': panelOpen }"
      :aria-expanded="panelOpen"
      @click="openPanel"
    >
      <span class="scope__trigger-icon" aria-hidden="true">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
          <ellipse cx="12" cy="5" rx="8" ry="3" />
          <path d="M4 5v6c0 1.7 3.6 3 8 3s8-1.3 8-3V5" />
          <path d="M4 11v6c0 1.7 3.6 3 8 3s8-1.3 8-3v-6" />
        </svg>
      </span>
      <span class="scope__trigger-copy">
        <strong>{{ summary.title }}</strong>
        <small>{{ summary.detail }}</small>
      </span>
      <span class="scope__badge">知识增强</span>
      <svg class="scope__trigger-chevron" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
        <path d="m6 9 6 6 6-6" />
      </svg>
    </button>

    <!-- 遮罩层：点击面板外部关闭，避免 document 监听与级联点击的时序冲突 -->
    <div v-if="panelOpen" class="scope__backdrop" @click="closePanel"></div>

    <div v-if="panelOpen" class="scope__panel">
      <div class="scope__panel-top">
        <nav class="scope__crumbs" aria-label="选择步骤">
          <button type="button" :class="{ current: step === 'mode' }" @click="step = 'mode'">问答范围</button>
          <template v-if="step !== 'mode'">
            <span class="scope__crumb-sep">/</span>
            <button type="button" :class="{ current: step === 'kb' }" @click="step = 'kb'">
              {{ mode === 'kb' ? '整个知识库' : '指定资料' }}
            </button>
          </template>
          <template v-if="step === 'resource'">
            <span class="scope__crumb-sep">/</span>
            <button type="button" class="current">勾选资料</button>
          </template>
        </nav>
        <button type="button" class="scope__panel-close" title="关闭" @click="closePanel">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <line x1="18" y1="6" x2="6" y2="18" />
            <line x1="6" y1="6" x2="18" y2="18" />
          </svg>
        </button>
      </div>

      <!-- 第一级：模式 -->
      <div v-if="step === 'mode'" class="scope__step">
        <p class="scope__step-title">选择问答范围</p>
        <div class="scope__modes" role="radiogroup" aria-label="问答范围模式">
          <button
            type="button"
            role="radio"
            :aria-checked="mode === 'kb'"
            class="scope__mode"
            :class="{ 'scope__mode--active': mode === 'kb' }"
            @click="pickMode('kb')"
          >
            <span class="scope__mode-icon" aria-hidden="true">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <ellipse cx="12" cy="5" rx="8" ry="3" />
                <path d="M4 5v6c0 1.7 3.6 3 8 3s8-1.3 8-3V5" />
                <path d="M4 11v6c0 1.7 3.6 3 8 3s8-1.3 8-3v-6" />
              </svg>
            </span>
            <span class="scope__mode-copy">
              <strong>整个知识库</strong>
              <small>检索所选知识库的全部资料</small>
            </span>
            <svg class="scope__mode-next" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <polyline points="9 18 15 12 9 6" />
            </svg>
          </button>

          <button
            type="button"
            role="radio"
            :aria-checked="mode === 'resources'"
            class="scope__mode"
            :class="{ 'scope__mode--active': mode === 'resources' }"
            @click="pickMode('resources')"
          >
            <span class="scope__mode-icon" aria-hidden="true">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
                <polyline points="14 2 14 8 20 8" />
                <line x1="15" y1="13" x2="9" y2="13" />
                <line x1="15" y1="17" x2="9" y2="17" />
              </svg>
            </span>
            <span class="scope__mode-copy">
              <strong>指定资料</strong>
              <small>只检索勾选的资料</small>
            </span>
            <svg class="scope__mode-next" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <polyline points="9 18 15 12 9 6" />
            </svg>
          </button>
        </div>
      </div>

      <!-- 第二级：知识库 -->
      <div v-else-if="step === 'kb'" class="scope__step">
        <p class="scope__step-title">{{ mode === 'kb' ? '选择一个知识库' : '选择资料所属知识库' }}</p>
        <p v-if="kbStore.list.length === 0" class="scope__empty">暂无知识库，请先在知识库页面创建。</p>
        <ul v-else class="scope__kb-list">
          <li v-for="kb in kbStore.list" :key="kb.id">
            <button
              type="button"
              class="scope__kb-item"
              :class="{ 'scope__kb-item--active': selectedKbId === kb.id }"
              @click="selectKb(kb.id)"
            >
              <span class="scope__kb-icon" aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M4 19.5A2.5 2.5 0 0 1 6.5 17H20" />
                  <path d="M6.5 2H20v20H6.5A2.5 2.5 0 0 1 4 19.5v-15A2.5 2.5 0 0 1 6.5 2z" />
                </svg>
              </span>
              <span class="scope__kb-name">{{ kb.name }}</span>
              <svg v-if="selectedKbId === kb.id" class="scope__kb-check" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <polyline points="20 6 9 17 4 12" />
              </svg>
            </button>
          </li>
        </ul>
      </div>

      <!-- 第三级：资料（仅指定资料模式） -->
      <div v-else class="scope__step">
        <p class="scope__step-title">勾选需要检索的资料</p>
        <p v-if="selectedKbId === null" class="scope__empty">请先选择一个知识库。</p>
        <p v-else-if="indexedResources.length === 0" class="scope__empty">该知识库暂无已索引资料，请先在知识库页面添加。</p>
        <template v-else>
          <div class="scope__resources-head">
            <span>{{ selectedKbName }} · 可检索资料</span>
            <span class="scope__resources-count">已选 {{ selectedResources.length }} 项</span>
          </div>
          <ul class="scope__resources">
            <li
              v-for="resource in indexedResources"
              :key="`${resource.resourceType}-${resource.resourceId}`"
              class="scope__resource"
              :class="{ 'scope__resource--selected': isSelected(resource.resourceType, resource.resourceId) }"
            >
              <label>
                <input
                  type="checkbox"
                  :checked="isSelected(resource.resourceType, resource.resourceId)"
                  @change="toggleResource(resource.resourceType, resource.resourceId)"
                />
                <span class="scope__resource-name">{{ resource.name ?? `${resource.resourceType} ${resource.resourceId}` }}</span>
                <span class="scope__resource-type">{{ resource.resourceType === 'NOTE' ? '笔记' : '文档' }}</span>
              </label>
            </li>
          </ul>
        </template>
        <div class="scope__panel-foot">
          <button type="button" class="scope__clear" @click="clearScope">清除范围</button>
          <button type="button" class="scope__done" @click="closePanel">完成</button>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.scope {
  position: relative;
  z-index: 5;
}
/* 全屏遮罩：捕获面板外部点击，层级低于面板 */
.scope__backdrop {
  position: fixed;
  inset: 0;
  z-index: 19;
  background: transparent;
}

/* ===== 触发入口 ===== */
.scope__trigger {
  position: relative;
  z-index: 20;
  display: inline-flex;
  align-items: center;
  gap: var(--space-3);
  min-width: 260px;
  padding: 8px 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg);
  color: var(--fg);
  text-align: left;
  box-shadow: var(--shadow-xs);
  transition: border-color var(--dur) var(--ease), box-shadow var(--dur) var(--ease),
    background-color var(--dur) var(--ease);
}
.scope__trigger:hover {
  border-color: var(--border-strong);
  background: var(--bg-hover);
}
.scope__trigger--active {
  border-color: var(--accent);
  background: var(--accent-soft);
}
.scope__trigger--open {
  box-shadow: var(--ring);
}
.scope__trigger-icon {
  display: grid;
  place-items: center;
  flex: none;
  width: 30px;
  height: 30px;
  border-radius: var(--radius-sm);
  background: var(--bg-soft);
  color: var(--fg-muted);
}
.scope__trigger--active .scope__trigger-icon {
  background: var(--accent);
  color: var(--accent-fg);
}
.scope__trigger-icon svg {
  width: 16px;
  height: 16px;
}
.scope__trigger-copy {
  display: flex;
  flex-direction: column;
  min-width: 0;
  gap: 1px;
}
.scope__trigger-copy strong {
  font-size: 13px;
  font-weight: 600;
  line-height: 1.3;
}
.scope__trigger-copy small {
  font-size: 11px;
  color: var(--fg-muted);
  line-height: 1.3;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.scope__badge {
  flex: none;
  margin-left: auto;
  padding: 2px 7px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent);
  font-size: 10px;
  font-weight: 500;
}
.scope__trigger--active .scope__badge {
  background: var(--bg);
}
.scope__trigger-chevron {
  flex: none;
  width: 14px;
  height: 14px;
  color: var(--fg-subtle);
  transition: transform var(--dur) var(--ease);
}
.scope__trigger--open .scope__trigger-chevron {
  transform: rotate(180deg);
}

/* ===== 弹出面板 ===== */
.scope__panel {
  position: absolute;
  top: calc(100% + 8px);
  right: 0;
  z-index: 20;
  width: 440px;
  max-width: calc(100vw - 40px);
  padding: var(--space-3);
  border: 1px solid var(--border);
  border-radius: var(--radius-lg);
  background: var(--bg);
  box-shadow: var(--shadow-md, 0 12px 32px rgba(0, 0, 0, 0.14));
  animation: scope-pop var(--dur-fast) var(--ease);
}
@keyframes scope-pop {
  from { opacity: 0; transform: translateY(-4px); }
  to { opacity: 1; transform: translateY(0); }
}
.scope__panel-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-2);
  padding-bottom: var(--space-2);
  border-bottom: 1px solid var(--border);
}
.scope__crumbs {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  font-size: 12px;
}
.scope__crumbs button {
  padding: 0;
  border: 0;
  background: none;
  color: var(--fg-muted);
  font-size: 12px;
  cursor: pointer;
}
.scope__crumbs button:hover {
  color: var(--fg);
}
.scope__crumbs button.current {
  color: var(--accent);
  font-weight: 600;
  cursor: default;
}
.scope__crumb-sep {
  color: var(--fg-subtle);
}
.scope__panel-close {
  display: grid;
  place-items: center;
  flex: none;
  width: 24px;
  height: 24px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--fg-subtle);
  cursor: pointer;
}
.scope__panel-close:hover {
  background: var(--bg-hover);
  color: var(--fg);
}
.scope__panel-close svg {
  width: 15px;
  height: 15px;
}
.scope__step {
  padding-top: var(--space-3);
}
.scope__step-title {
  margin: 0 0 var(--space-3);
  font-size: 13px;
  font-weight: 600;
  color: var(--fg);
}
.scope__empty {
  margin: 0;
  padding: var(--space-4);
  border-radius: var(--radius);
  background: var(--bg-soft);
  color: var(--fg-muted);
  font-size: 12px;
  text-align: center;
}

/* ===== 模式卡片 ===== */
.scope__modes {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-2);
}
.scope__mode {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  min-width: 0;
  padding: var(--space-3);
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg);
  color: var(--fg);
  text-align: left;
  transition: border-color var(--dur) var(--ease), background-color var(--dur) var(--ease),
    box-shadow var(--dur) var(--ease);
}
.scope__mode:hover {
  border-color: var(--border-strong);
  background: var(--bg-hover);
}
.scope__mode--active,
.scope__mode--active:hover {
  border-color: var(--accent);
  background: var(--accent-soft);
}
.scope__mode-icon {
  display: grid;
  place-items: center;
  flex: none;
  width: 32px;
  height: 32px;
  border-radius: var(--radius-sm);
  background: var(--bg-soft);
  color: var(--fg-muted);
}
.scope__mode--active .scope__mode-icon {
  background: var(--accent);
  color: var(--accent-fg);
}
.scope__mode-icon svg {
  width: 17px;
  height: 17px;
}
.scope__mode-copy {
  display: flex;
  flex-direction: column;
  min-width: 0;
  gap: 1px;
}
.scope__mode-copy strong {
  font-size: 13px;
  font-weight: 600;
  line-height: 1.4;
}
.scope__mode-copy small {
  font-size: 11px;
  color: var(--fg-muted);
  line-height: 1.4;
}
.scope__mode-next {
  flex: none;
  width: 14px;
  height: 14px;
  margin-left: auto;
  color: var(--fg-subtle);
}
.scope__mode:hover .scope__mode-next {
  color: var(--accent);
}

/* ===== 知识库列表 ===== */
.scope__kb-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  max-height: 260px;
  overflow-y: auto;
}
.scope__kb-item {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  width: 100%;
  padding: 9px var(--space-3);
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg);
  color: var(--fg);
  text-align: left;
  cursor: pointer;
  transition: border-color var(--dur) var(--ease), background-color var(--dur) var(--ease);
}
.scope__kb-item:hover {
  border-color: var(--border-strong);
  background: var(--bg-hover);
}
.scope__kb-item--active,
.scope__kb-item--active:hover {
  border-color: var(--accent);
  background: var(--accent-soft);
}
.scope__kb-icon {
  display: grid;
  place-items: center;
  flex: none;
  width: 26px;
  height: 26px;
  border-radius: var(--radius-sm);
  background: var(--bg-soft);
  color: var(--fg-muted);
}
.scope__kb-icon svg {
  width: 14px;
  height: 14px;
}
.scope__kb-item--active .scope__kb-icon {
  background: var(--accent);
  color: var(--accent-fg);
}
.scope__kb-name {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.scope__kb-check {
  flex: none;
  width: 16px;
  height: 16px;
  color: var(--accent);
}

/* ===== 资料列表 ===== */
.scope__resources-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: var(--space-2);
  font-size: 12px;
  font-weight: 500;
  color: var(--fg-muted);
}
.scope__resources-count {
  font-size: 11px;
  font-weight: 400;
  color: var(--fg-subtle);
}
.scope__resources {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  grid-template-columns: 1fr;
  gap: var(--space-2);
  max-height: 240px;
  overflow-y: auto;
}
.scope__resource {
  min-width: 0;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg);
  transition: border-color var(--dur) var(--ease), background-color var(--dur) var(--ease);
}
.scope__resource:hover {
  border-color: var(--border-strong);
  background: var(--bg-hover);
}
.scope__resource--selected,
.scope__resource--selected:hover {
  border-color: var(--accent);
  background: var(--accent-soft);
}
.scope__resource label {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  padding: 8px var(--space-3);
  cursor: pointer;
  font-size: 13px;
}
.scope__resource input {
  flex: none;
  width: 15px;
  height: 15px;
  margin: 0;
  accent-color: var(--accent);
  cursor: pointer;
}
.scope__resource-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--fg);
}
.scope__resource-type {
  flex: none;
  padding: 1px 6px;
  border-radius: var(--radius-sm);
  background: var(--bg-soft);
  color: var(--fg-subtle);
  font-size: 11px;
}
.scope__resource--selected .scope__resource-type {
  background: var(--bg);
  color: var(--accent);
}

/* ===== 面板底部 ===== */
.scope__panel-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-2);
  margin-top: var(--space-3);
  padding-top: var(--space-3);
  border-top: 1px solid var(--border);
}
.scope__clear {
  padding: 5px 10px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--fg-muted);
  font-size: 12px;
  cursor: pointer;
}
.scope__clear:hover {
  background: var(--bg-hover);
  color: var(--fg);
}
.scope__done {
  padding: 6px 16px;
  border: 0;
  border-radius: var(--radius-sm);
  background: var(--accent);
  color: var(--accent-fg);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}
.scope__done:hover {
  filter: brightness(1.06);
}
</style>
