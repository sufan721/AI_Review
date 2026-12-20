<script setup lang="ts">
// 用户排行行与排序字段类型
import type { DashboardUserRow, UserSort } from '../../types/dashboard'
// 活跃时间、字节、Token 格式化工具
import { formatActiveAt, formatBytes, formatTokens } from '../../utils/dashboard'
// 额度进度条组件
import UsageBar from './UsageBar.vue'

// 组件属性：排行数据、当前排序字段/方向、选中项、加载态
const props = defineProps<{
  rows: DashboardUserRow[]      // 排行行列表
  sort: UserSort                // 当前排序字段
  order: 'asc' | 'desc'         // 当前排序方向
  selectedId: number | null     // 当前选中的用户 id
  loading: boolean              // 是否加载中
}>()

// 组件事件：更新排序字段、更新排序方向、选中用户
const emit = defineEmits<{
  (e: 'update:sort', value: UserSort): void
  (e: 'update:order', value: 'asc' | 'desc'): void
  (e: 'select', userId: number): void
}>()

// 可排序字段及其中文标签
const sorts: { key: UserSort; label: string }[] = [
  { key: 'token', label: 'Token' },
  { key: 'storage', label: '存储' },
  { key: 'calls', label: '调用次数' },
]

// 切换排序：同字段则翻转方向，不同字段则切换字段并重置为降序
function toggleSort(key: UserSort): void {
  // 点击的是当前字段：翻转方向
  if (props.sort === key) {
    emit('update:order', props.order === 'desc' ? 'asc' : 'desc')
    return
  }
  // 切换字段并重置为降序
  emit('update:sort', key)
  emit('update:order', 'desc')
}

// 按当前排序字段把行数据格式化为可读文本
function valueOf(row: DashboardUserRow): string {
  // 存储排序展示字节
  if (props.sort === 'storage') return formatBytes(row.storageUsed)
  // 调用次数排序展示次数
  if (props.sort === 'calls') return `${row.callCount} 次`
  // 默认展示 Token
  return formatTokens(row.tokenUsed)
}
</script>

<template>
  <div class="rank">
    <!-- 排序标签页 -->
    <div class="rank__tabs" role="tablist" aria-label="排序依据">
      <button
        v-for="item in sorts"
        :key="item.key"
        type="button"
        role="tab"
        class="rank__tab"
        :class="{ 'is-active': sort === item.key }"
        :aria-selected="sort === item.key"
        @click="toggleSort(item.key)"
      >
        <!-- 标签文字 -->
        {{ item.label }}
        <!-- 当前字段显示升降序箭头 -->
        <span v-if="sort === item.key" class="rank__arrow">{{ order === 'desc' ? '↓' : '↑' }}</span>
      </button>
    </div>

    <!-- 加载态提示 -->
    <div v-if="loading" class="rank__empty">加载中…</div>
    <!-- 空数据提示 -->
    <div v-else-if="rows.length === 0" class="rank__empty">没有匹配的用户</div>

    <!-- 排行列表 -->
    <ol v-else class="rank__list">
      <li
        v-for="(row, index) in rows"
        :key="row.userId"
        class="rank__item"
        :class="{ 'is-selected': selectedId === row.userId }"
      >
        <!-- 每行是一个按钮，点击选中该用户 -->
        <button type="button" class="rank__button" @click="emit('select', row.userId)">
          <!-- 序号，前三名高亮 -->
          <span class="rank__index" :class="{ 'is-top': index < 3 }">{{ index + 1 }}</span>
          <span class="rank__main">
            <!-- 用户昵称/登录名 -->
            <span class="rank__name">
              {{ row.nickname ?? row.username }}
              <span class="rank__username">@{{ row.username }}</span>
            </span>
            <!-- 元信息：指标 + 最近活跃 -->
            <span class="rank__meta">
              <span class="rank__metric">{{ valueOf(row) }}</span>
              <span class="rank__dot">·</span>
              <span>{{ formatActiveAt(row.lastActiveAt) }}</span>
            </span>
            <!-- 进度条：存储排序用存储百分比，否则用 Token 百分比 -->
            <UsageBar
              :percent="sort === 'storage' ? row.storagePercent : row.tokenPercent"
              class="rank__bar"
            />
          </span>
        </button>
      </li>
    </ol>
  </div>
</template>

<style scoped>
/* 根：纵向布局，可压缩 */
.rank {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  min-width: 0;
}

/* 排序标签容器 */
.rank__tabs {
  display: inline-flex;
  gap: 2px;
  padding: 3px;
  background: var(--bg-soft);
  border-radius: var(--radius);
  align-self: flex-start;
}

/* 单个排序标签按钮 */
.rank__tab {
  padding: 6px 12px;
  font-size: 12px;
  color: var(--fg-muted);
  background: transparent;
  border: 0;
  border-radius: calc(var(--radius) - 2px);
  cursor: pointer;
}

/* 激活的标签 */
.rank__tab.is-active {
  color: var(--fg);
  background: var(--bg);
  box-shadow: var(--shadow-xs);
}

/* 升降序箭头 */
.rank__arrow {
  font-size: 11px;
  color: var(--accent);
}

/* 列表：去默认样式，限高滚动 */
.rank__list {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin: 0;
  padding: 0;
  list-style: none;
  max-height: 420px;
  overflow-y: auto;
}

/* 列表项 */
.rank__item {
  border-radius: var(--radius);
}

/* 选中项高亮 */
.rank__item.is-selected {
  background: var(--accent-soft);
}

/* 行按钮：整行可点击 */
.rank__button {
  display: flex;
  gap: var(--space-3);
  width: 100%;
  padding: var(--space-2) var(--space-3);
  text-align: left;
  background: transparent;
  border: 0;
  border-radius: var(--radius);
  cursor: pointer;
}

/* 行悬停效果 */
.rank__button:hover {
  background: var(--bg-hover);
}

/* 序号徽标 */
.rank__index {
  flex-shrink: 0;
  width: 22px;
  height: 22px;
  display: grid;
  place-items: center;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  color: var(--fg-subtle);
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
}

/* 前三名序号强调 */
.rank__index.is-top {
  color: var(--accent);
  border-color: var(--accent);
  background: var(--accent-soft);
}

/* 主信息区：纵向排列，可压缩 */
.rank__main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  flex: 1;
  min-width: 0;
}

/* 用户名：超出省略 */
.rank__name {
  font-size: 13px;
  color: var(--fg);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* 登录名 */
.rank__username {
  font-size: 11px;
  color: var(--fg-subtle);
}

/* 元信息行 */
.rank__meta {
  display: flex;
  gap: 6px;
  font-size: 11px;
  color: var(--fg-subtle);
}

/* 指标值：等宽数字 */
.rank__metric {
  font-variant-numeric: tabular-nums;
  color: var(--fg-muted);
}

/* 进度条：顶部留一点间距 */
.rank__bar {
  margin-top: 2px;
}

/* 空/加载态提示 */
.rank__empty {
  padding: var(--space-8) 0;
  text-align: center;
  font-size: 13px;
  color: var(--fg-subtle);
}
</style>
