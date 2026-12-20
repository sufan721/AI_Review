<script setup lang="ts">
// Vue 计算属性
import { computed } from 'vue'
// 用户详情类型
import type { DashboardUserDetail } from '../../types/dashboard'
// Token 格式化与场景中文标签工具
import { formatTokens, sceneLabel } from '../../utils/dashboard'

/**
 * 个人用量明细：左右两栏展示「场景分布」与「最近调用」。
 *
 * <p>刻意不含用户信息与额度进度——那些已经在上方 KPI 卡里，重复展示只会挤占版面。
 */
// 组件属性：详情数据与加载态
const props = defineProps<{
  detail: DashboardUserDetail | null
  loading: boolean
}>()

// 各场景 Token 合计（用于计算占比）
const totalTokens = computed(() => {
  const scenes = props.detail?.scenes ?? []
  return scenes.reduce((sum, scene) => sum + scene.tokens, 0)
})

/** 场景按占比排序展示，条形宽度即份额。 */
const scenes = computed(() => {
  const rows = props.detail?.scenes ?? []
  return rows.map((scene) => ({
    ...scene,                       // 保留原字段
    label: sceneLabel(scene.scene), // 中文场景名
    // 占比：总量为 0 时为 0，否则按百分比
    share: totalTokens.value === 0 ? 0 : (scene.tokens * 100) / totalTokens.value,
  }))
})

// 最近调用列表
const recent = computed(() => props.detail?.recent ?? [])

// 场景色板（与全站语义色一致）
const SCENE_COLORS = ['var(--accent)', 'var(--success)', 'var(--warning)', 'var(--fg-subtle)']

// 按序号循环取色
function sceneColor(index: number): string {
  return SCENE_COLORS[index % SCENE_COLORS.length]
}

// 时间截断：后端返回 "2026-12-09 16:41:43"，列表只保留 月-日 时:分
function shortTime(value: string): string {
  return value.length >= 16 ? value.slice(5, 16) : value
}
</script>

<template>
  <!-- 加载态 -->
  <div v-if="loading" class="mine__empty">加载中…</div>
  <!-- 无数据态 -->
  <div v-else-if="detail === null" class="mine__empty">暂无数据</div>

  <!-- 有数据：左右两栏 -->
  <div v-else class="mine">
    <!-- 左栏：场景分布 -->
    <section class="mine__col" aria-label="场景分布">
      <h3 class="mine__label">场景分布</h3>
      <!-- 空态提示 -->
      <p v-if="scenes.length === 0" class="mine__empty mine__empty--small">
        还没有调用记录，去「问答」提几个问题就会出现在这里。
      </p>
      <!-- 场景列表 -->
      <ul v-else class="mine__scenes">
        <li v-for="(scene, index) in scenes" :key="scene.scene" class="mine__scene">
          <!-- 色点 -->
          <span class="mine__dot" :style="{ background: sceneColor(index) }" />
          <!-- 场景名 -->
          <span class="mine__scene-name">{{ scene.label }}</span>
          <!-- Token -->
          <span class="mine__scene-tokens">{{ formatTokens(scene.tokens) }}</span>
          <!-- 调用次数 -->
          <span class="mine__scene-calls">{{ scene.calls }} 次</span>
          <!-- 占比条形轨道 -->
          <span class="mine__track">
            <!-- 占比条形：宽度即份额 -->
            <span class="mine__fill" :style="{ width: `${scene.share}%`, background: sceneColor(index) }" />
          </span>
        </li>
      </ul>
    </section>

    <!-- 右栏：最近调用 -->
    <section class="mine__col" aria-label="最近调用">
      <h3 class="mine__label">最近调用</h3>
      <p v-if="recent.length === 0" class="mine__empty mine__empty--small">暂无调用记录。</p>
      <ol v-else class="mine__recent">
        <li v-for="(call, index) in recent" :key="index" class="mine__call">
          <!-- 时间 -->
          <time class="mine__call-time">{{ shortTime(call.createdAt) }}</time>
          <!-- 场景 -->
          <span class="mine__call-scene">{{ sceneLabel(call.scene) }}</span>
          <!-- 模型 -->
          <span class="mine__call-model">{{ call.model }}</span>
          <!-- Token -->
          <span class="mine__call-tokens">{{ formatTokens(call.tokens) }}</span>
        </li>
      </ol>
    </section>
  </div>
</template>

<style scoped>
/* 根：两列网格 */
.mine {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: var(--space-6);
}

/* 单栏：纵向排列 */
.mine__col {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
}

/* 两栏之间加一条发丝线，比空白更清楚地分隔 */
.mine__col + .mine__col {
  padding-left: var(--space-6);
  border-left: 1px solid var(--border);
}

/* 栏标题 */
.mine__label {
  margin: 0;
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: var(--fg-subtle);
}

/* 场景/调用列表 */
.mine__scenes,
.mine__recent {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

/* 场景行：两行网格（第一行是点/名称/token/次数，第二行是占比条） */
.mine__scene {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto auto;
  grid-template-rows: auto auto;
  align-items: center;
  gap: 4px 8px;
  font-size: 13px;
}

/* 场景色点 */
.mine__dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
}

/* 场景名 */
.mine__scene-name {
  color: var(--fg);
}

/* 场景 Token：等宽数字加粗 */
.mine__scene-tokens {
  font-variant-numeric: tabular-nums;
  color: var(--fg);
  font-weight: 600;
}

/* 场景调用次数 */
.mine__scene-calls {
  font-size: 11px;
  color: var(--fg-subtle);
}

/* 占比条形轨道 */
.mine__track {
  grid-column: 2 / -1;
  height: 4px;
  overflow: hidden;
  background: var(--bg-soft);
  border-radius: var(--radius-pill);
}

/* 占比条形填充 */
.mine__fill {
  display: block;
  height: 100%;
  border-radius: var(--radius-pill);
  transition: width 320ms ease;
}

/* 调用行：网格布局 */
.mine__call {
  display: grid;
  grid-template-columns: auto auto minmax(0, 1fr) auto;
  align-items: baseline;
  gap: 10px;
  font-size: 12px;
}

/* 调用时间 */
.mine__call-time {
  font-variant-numeric: tabular-nums;
  color: var(--fg-subtle);
}

/* 调用场景 */
.mine__call-scene {
  color: var(--fg-muted);
}

/* 调用模型：超出省略 */
.mine__call-model {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 11px;
  color: var(--fg-subtle);
}

/* 调用 Token */
.mine__call-tokens {
  font-variant-numeric: tabular-nums;
  color: var(--fg);
}

/* 空态 */
.mine__empty {
  padding: var(--space-6) 0;
  text-align: center;
  font-size: 12px;
  color: var(--fg-subtle);
}

/* 小号空态：左对齐 */
.mine__empty--small {
  padding: var(--space-3) 0;
  text-align: left;
}

/* 窄屏改为单列，两栏分隔改为上下分隔 */
@media (max-width: 900px) {
  .mine {
    grid-template-columns: minmax(0, 1fr);
  }

  .mine__col + .mine__col {
    padding-left: 0;
    padding-top: var(--space-4);
    border-left: 0;
    border-top: 1px solid var(--border);
  }
}
</style>
