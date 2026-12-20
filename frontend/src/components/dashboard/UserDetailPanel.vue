<script setup lang="ts">
// 用户详情类型
import type { DashboardUserDetail } from '../../types/dashboard'
// 格式化工具：字节、Token、百分比、场景中文标签
import {
  formatBytes,
  formatTokens,
  formatPercent,
  sceneLabel,
} from '../../utils/dashboard'
// 额度进度条组件
import UsageBar from './UsageBar.vue'

// 组件属性：详情数据、加载态、是否显示关闭按钮、是否扁平模式
const props = withDefaults(
  defineProps<{
    detail: DashboardUserDetail | null
    loading: boolean
    /** 是否显示右上角关闭按钮（嵌入页面内嵌使用时传 false）。 */
    closable?: boolean
    /** 嵌入模式：去掉自身的卡片描边与内边距。 */
    flat?: boolean
  }>(),
  { closable: true, flat: false },
)

// 组件事件：请求关闭
const emit = defineEmits<{ (e: 'close'): void }>()

/** 场景配色沿用主题语义色，保证与全站一致。 */
function sceneColor(index: number): string {
  // 调色板，按序号循环取色
  const palette = ['var(--accent)', 'var(--success)', 'var(--warning)', 'var(--fg-subtle)']
  return palette[index % palette.length]
}
</script>

<template>
  <!-- 详情侧栏容器，扁平模式去掉自身描边 -->
  <aside class="detail" :class="{ 'detail--flat': props.flat }" aria-label="用户资源详情">
    <!-- 头部：用户信息 + 关闭按钮 -->
    <header class="detail__head">
      <div>
        <p class="detail__eyebrow">用户详情</p>
        <!-- 优先昵称，其次用户名，都没有用占位符 -->
        <h2 class="detail__title">
          {{ detail?.user.nickname ?? detail?.user.username ?? '—' }}
        </h2>
        <!-- 有数据时显示登录名与累计调用 -->
        <p v-if="detail !== null" class="detail__sub">
          @{{ detail.user.username }} · 累计调用 {{ detail.user.callCount }} 次
        </p>
      </div>
      <!-- 关闭按钮：仅在 closable 时显示 -->
      <button v-if="closable" type="button" class="detail__close" aria-label="关闭" @click="emit('close')">✕</button>
    </header>

    <!-- 加载态 -->
    <div v-if="loading" class="detail__empty">加载中…</div>
    <!-- 无数据态 -->
    <div v-else-if="detail === null" class="detail__empty">点击左侧用户查看详情</div>

    <!-- 有数据时展示三大块 -->
    <template v-else>
      <!-- Token 用量块 -->
      <section class="detail__block">
        <div class="detail__row">
          <span>Token 用量</span>
          <strong>{{ formatTokens(detail.user.tokenUsed) }}</strong>
        </div>
        <!-- 进度条 -->
        <UsageBar :percent="detail.user.tokenPercent" />
        <div class="detail__row detail__row--muted">
          <span>剩余 {{ formatTokens(detail.user.tokenRemaining) }}</span>
          <span>额度 {{ formatTokens(detail.user.tokenQuota) }}（{{ formatPercent(detail.user.tokenPercent) }}）</span>
        </div>
      </section>

      <!-- 存储占用块 -->
      <section class="detail__block">
        <div class="detail__row">
          <span>存储占用</span>
          <strong>{{ formatBytes(detail.user.storageUsed) }}</strong>
        </div>
        <UsageBar :percent="detail.user.storagePercent" />
        <div class="detail__row detail__row--muted">
          <span>剩余 {{ formatBytes(detail.user.storageRemaining) }}</span>
          <span>额度 {{ formatBytes(detail.user.storageQuota) }}</span>
        </div>
      </section>

      <!-- 场景分布块 -->
      <section class="detail__block">
        <h3 class="detail__label">场景分布</h3>
        <!-- 空态 -->
        <div v-if="detail.scenes.length === 0" class="detail__empty detail__empty--small">
          还没有调用记录
        </div>
        <!-- 场景列表 -->
        <ul v-else class="detail__scenes">
          <li v-for="(scene, index) in detail.scenes" :key="scene.scene" class="detail__scene">
            <!-- 场景色点 -->
            <span class="detail__dot" :style="{ background: sceneColor(index) }" />
            <!-- 场景中文名 -->
            <span class="detail__scene-name">{{ sceneLabel(scene.scene) }}</span>
            <!-- Token 值 -->
            <span class="detail__scene-value">{{ formatTokens(scene.tokens) }}</span>
            <!-- 调用次数 -->
            <span class="detail__scene-calls">{{ scene.calls }} 次</span>
          </li>
        </ul>
      </section>

      <!-- 最近调用块 -->
      <section class="detail__block">
        <h3 class="detail__label">最近调用</h3>
        <ul v-if="detail.recent.length > 0" class="detail__recent">
          <li v-for="(call, index) in detail.recent" :key="index" class="detail__call">
            <!-- 场景 -->
            <span class="detail__call-scene">{{ sceneLabel(call.scene) }}</span>
            <!-- 模型名 -->
            <span class="detail__call-model">{{ call.model }}</span>
            <!-- Token 值 -->
            <span class="detail__call-tokens">{{ formatTokens(call.tokens) }}</span>
            <!-- 时间（截取 月-日 时:分） -->
            <time class="detail__call-time">{{ call.createdAt.slice(5, 16) }}</time>
          </li>
        </ul>
        <!-- 无记录态 -->
        <div v-else class="detail__empty detail__empty--small">暂无记录</div>
      </section>
    </template>
  </aside>
</template>

<style scoped>
/* 详情面板根：纵向布局，占满高度 */
.detail {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
  height: 100%;
  padding: var(--space-5);
  background: var(--bg);
  border: 1px solid var(--border);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-xs);
}

/* 嵌入卡片内部使用时去掉自身容器样式，避免双层描边 */
.detail--flat {
  padding: 0;
  background: transparent;
  border: 0;
  border-radius: 0;
  box-shadow: none;
}

/* 头部：标题与关闭按钮分居两侧 */
.detail__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}

/* 小字眉标 */
.detail__eyebrow {
  margin: 0 0 4px;
  font-size: 11px;
  letter-spacing: 0.14em;
  text-transform: uppercase;
  color: var(--fg-subtle);
}

/* 标题 */
.detail__title {
  margin: 0;
  font-size: 18px;
  color: var(--fg);
}

/* 副信息 */
.detail__sub {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--fg-subtle);
}

/* 关闭按钮 */
.detail__close {
  width: 28px;
  height: 28px;
  color: var(--fg-subtle);
  background: transparent;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  cursor: pointer;
}

/* 关闭按钮悬停 */
.detail__close:hover {
  color: var(--fg);
  background: var(--bg-hover);
}

/* 内容块：块间用虚线分隔 */
.detail__block {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  padding-bottom: var(--space-4);
  border-bottom: 1px dashed var(--border);
}

/* 最后一块去掉分隔线 */
.detail__block:last-child {
  border-bottom: 0;
  padding-bottom: 0;
}

/* 单行信息：标签与值分居两侧 */
.detail__row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--space-3);
  font-size: 13px;
  color: var(--fg-muted);
}

/* 行内的主数值 */
.detail__row strong {
  font-size: 16px;
  color: var(--fg);
  font-variant-numeric: tabular-nums;
}

/* 次要行（额度/剩余） */
.detail__row--muted {
  font-size: 11px;
  color: var(--fg-subtle);
}

/* 小节标签 */
.detail__label {
  margin: 0;
  font-size: 12px;
  font-weight: 600;
  color: var(--fg-muted);
}

/* 场景/最近调用列表 */
.detail__scenes,
.detail__recent {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

/* 场景行与调用行：网格布局 */
.detail__scene,
.detail__call {
  display: grid;
  grid-template-columns: auto 1fr auto auto;
  align-items: center;
  gap: var(--space-2);
  font-size: 12px;
  color: var(--fg-muted);
}

/* 场景色点 */
.detail__dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
}

/* 数值列：等宽数字 */
.detail__scene-value,
.detail__scene-calls,
.detail__call-tokens {
  font-variant-numeric: tabular-nums;
  color: var(--fg);
}

/* 调用场景名 */
.detail__call-scene {
  color: var(--fg);
}

/* 调用模型名：超出省略 */
.detail__call-model {
  font-size: 11px;
  color: var(--fg-subtle);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* 调用时间 */
.detail__call-time {
  font-size: 11px;
  color: var(--fg-subtle);
  font-variant-numeric: tabular-nums;
}

/* 空态 */
.detail__empty {
  padding: var(--space-6) 0;
  text-align: center;
  font-size: 12px;
  color: var(--fg-subtle);
}

/* 小号空态 */
.detail__empty--small {
  padding: var(--space-3) 0;
}
</style>
