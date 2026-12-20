<script setup lang="ts">
/** 大屏卡片外壳：标题 + 右侧操作区 + 内容插槽，统一间距与描边。 */
// 组件对外属性：标题与可选副标题
defineProps<{
  title: string      // 卡片标题
  subtitle?: string  // 卡片副标题（可选）
}>()
</script>

<template>
  <!-- 卡片根容器 -->
  <section class="dash-card">
    <!-- 卡片头部：文字区 + 右侧操作区 -->
    <header class="dash-card__head">
      <div class="dash-card__text">
        <!-- 卡片标题 -->
        <h2 class="dash-card__title">{{ title }}</h2>
        <!-- 副标题：有值才渲染 -->
        <p v-if="subtitle !== undefined && subtitle !== ''" class="dash-card__sub">{{ subtitle }}</p>
      </div>
      <!-- 右侧操作区插槽（如趋势粒度切换、搜索框等） -->
      <div class="dash-card__extra">
        <slot name="extra" />
      </div>
    </header>
    <!-- 卡片内容区：默认插槽 -->
    <div class="dash-card__body">
      <slot />
    </div>
  </section>
</template>

<style scoped>
/* 卡片根：纵向布局，统一留白、背景、描边、圆角与轻投影 */
.dash-card {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
  min-width: 0;
  padding: var(--space-5);
  background: var(--bg);
  border: 1px solid var(--border);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-xs);
}

/* 头部：标题文字与操作区分居两侧 */
.dash-card__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
}

/* 文字区容器，允许被压缩 */
.dash-card__text {
  min-width: 0;
}

/* 标题样式 */
.dash-card__title {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  letter-spacing: 0.02em;
  color: var(--fg);
}

/* 副标题样式 */
.dash-card__sub {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--fg-subtle);
}

/* 右侧操作区：横向排列且不被压缩 */
.dash-card__extra {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  flex-shrink: 0;
}

/* 内容区：可压缩并占据剩余高度 */
.dash-card__body {
  min-width: 0;
  flex: 1;
}
</style>
