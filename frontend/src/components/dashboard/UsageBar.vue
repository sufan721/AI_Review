<script setup lang="ts">
// Vue 计算属性
import { computed } from 'vue'
// 百分比格式化工具
import { formatPercent } from '../../utils/dashboard'

/** 额度进度条：使用率越高越醒目，接近上限自动转警示色。 */
// 组件属性：百分比与色调模式（默认 auto）
const props = withDefaults(defineProps<{ percent: number; tone?: 'auto' | 'accent' }>(), {
  tone: 'auto',
})

// 依据百分比计算最终色调：accent / warning / danger
const resolved = computed<'accent' | 'warning' | 'danger'>(() => {
  // 显式指定 accent 时直接用
  if (props.tone === 'accent') return 'accent'
  // 达到 90% 用危险色
  if (props.percent >= 90) return 'danger'
  // 达到 70% 用警示色
  if (props.percent >= 70) return 'warning'
  // 其余用默认强调色
  return 'accent'
})

// 进度条宽度：把百分比钳到 0~100 后转成 CSS 宽度
const width = computed(() => `${Math.min(Math.max(props.percent, 0), 100)}%`)
</script>

<template>
  <!-- 进度条容器，按色调追加修饰类 -->
  <div class="usage-bar" :class="`usage-bar--${resolved}`">
    <!-- 轨道 -->
    <div class="usage-bar__track">
      <!-- 填充条，宽度由计算属性驱动 -->
      <div class="usage-bar__fill" :style="{ width }" />
    </div>
    <!-- 百分比文字 -->
    <span class="usage-bar__value">{{ formatPercent(percent) }}</span>
  </div>
</template>

<style scoped>
/* 根：横向排列，可压缩 */
.usage-bar {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  min-width: 0;
}

/* 轨道：占据剩余宽度，圆角胶囊 */
.usage-bar__track {
  flex: 1;
  height: 6px;
  min-width: 48px;
  overflow: hidden;
  background: var(--bg-soft);
  border-radius: var(--radius-pill);
}

/* 填充条：默认强调色，宽度过渡动画 */
.usage-bar__fill {
  height: 100%;
  border-radius: var(--radius-pill);
  background: var(--accent);
  transition: width 360ms ease;
}

/* 警示色调的填充条 */
.usage-bar--warning .usage-bar__fill {
  background: var(--warning);
}

/* 危险色调的填充条 */
.usage-bar--danger .usage-bar__fill {
  background: var(--danger);
}

/* 百分比文字：等宽数字，不参与压缩 */
.usage-bar__value {
  flex-shrink: 0;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  color: var(--fg-muted);
}
</style>
