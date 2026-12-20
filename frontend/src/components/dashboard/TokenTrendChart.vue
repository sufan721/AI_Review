<script setup lang="ts">
// Vue 生命周期与响应式 API
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
// ECharts 核心
import * as echarts from 'echarts/core'
// ECharts 核心配置与实例类型
import type { EChartsCoreOption, EChartsType } from 'echarts/core'
// 折线图模块
import { LineChart } from 'echarts/charts'
// 网格、提示框、图例组件
import { GridComponent, TooltipComponent, LegendComponent } from 'echarts/components'
// Canvas 渲染器
import { CanvasRenderer } from 'echarts/renderers'
// 趋势点位类型
import type { DashboardTrendPoint } from '../../types/dashboard'
// Token 格式化工具
import { formatTokens } from '../../utils/dashboard'

// 按需注册 ECharts 模块，减小打包体积
echarts.use([LineChart, GridComponent, TooltipComponent, LegendComponent, CanvasRenderer])

// 组件属性：点位、粒度、加载态
const props = defineProps<{
  points: DashboardTrendPoint[]           // 趋势点位
  granularity: 'day' | 'week' | 'month'   // 时间粒度
  loading: boolean                        // 加载态
}>()

// 图表容器 DOM 引用
const host = ref<HTMLDivElement | null>(null)
// ECharts 实例（可能为 null）
let chart: EChartsType | null = null
// 尺寸观察器：容器尺寸变化时自适应
let observer: ResizeObserver | null = null
/** 只在首次渲染播放入场动画；后续轮询更新禁掉动画，避免数据一刷新就整图重播。 */
let hasRendered = false

/** 主题色从 CSS 变量读取，保证图表与项目暖色体系一致，不在这里写死色值。 */
function token(name: string, fallback: string): string {
  // 读 CSS 变量值并去空格；为空时用兜底色
  const value = getComputedStyle(document.documentElement).getPropertyValue(name).trim()
  return value === '' ? fallback : value
}

// 组装 ECharts 配置；animate 决定是否播放入场动画
function buildOption(animate: boolean): EChartsCoreOption {
  // 读取主题色变量
  const accent = token('--accent', '#2c5570')
  const subtle = token('--fg-subtle', '#7b7266')
  const border = token('--border', '#e5ded1')
  const fg = token('--fg', '#1f1b16')

  return {
    // 动画开关与时长（首次播放，后续更新禁用）
    animation: animate,
    animationDuration: animate ? 600 : 0,
    animationDurationUpdate: animate ? 300 : 0,
    // 网格边距：containLabel 让标签不溢出
    grid: { left: 8, right: 8, top: 32, bottom: 4, containLabel: true },
    // 提示框：跟随坐标轴
    tooltip: {
      trigger: 'axis',
      backgroundColor: 'rgba(31,27,22,0.92)',
      borderWidth: 0,
      textStyle: { color: '#fdfbf7', fontSize: 12 },
      // 自定义提示内容：桶标签 + 各系列格式化值
      formatter: (params: unknown) => {
        const rows = params as { axisValue: string; seriesName: string; value: number }[]
        if (rows.length === 0) return ''
        // 头部显示桶标签
        const head = `<div style="margin-bottom:4px">${rows[0].axisValue}</div>`
        // 每个系列一行，数值用 formatTokens 格式化
        const body = rows
          .map((row) => `${row.seriesName}：<b>${formatTokens(row.value)}</b>`)
          .join('<br/>')
        return head + body
      },
    },
    // 图例：右上角
    legend: {
      top: 0,
      right: 0,
      itemWidth: 10,
      itemHeight: 10,
      textStyle: { color: subtle, fontSize: 11 },
    },
    // X 轴：类目轴，数据为桶标签
    xAxis: {
      type: 'category',
      boundaryGap: false,
      data: props.points.map((point) => point.label),
      axisLine: { lineStyle: { color: border } },
      axisTick: { show: false },
      axisLabel: {
        color: subtle,
        fontSize: 11,
        // 月粒度保留完整 yyyy-MM，其余只显示 MM-dd（截掉年份）
        formatter: (value: string) => {
          if (props.granularity === 'month') return value
          return value.slice(5)
        },
      },
    },
    // 双 Y 轴：左轴 Token，右轴调用次数（右轴隐藏刻度避免拥挤）
    yAxis: [
      {
        type: 'value',
        axisLabel: {
          color: subtle,
          fontSize: 11,
          formatter: (value: number) => formatTokens(value),
        },
        splitLine: { lineStyle: { color: border, type: 'dashed' } },
      },
      {
        type: 'value',
        axisLabel: { show: false },
        splitLine: { show: false },
      },
    ],
    // 两个折线系列
    series: [
      {
        name: 'Token 消耗',
        type: 'line',
        smooth: true,
        symbol: 'circle',
        symbolSize: 6,
        // 点位过多时不显示标记点
        showSymbol: props.points.length <= 32,
        data: props.points.map((point) => point.tokens),
        lineStyle: { width: 2.5, color: accent },
        itemStyle: { color: accent },
        // 面积填充渐变
        areaStyle: {
          color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
            { offset: 0, color: 'rgba(44,85,112,0.28)' },
            { offset: 1, color: 'rgba(44,85,112,0.01)' },
          ]),
        },
      },
      {
        name: '调用次数',
        type: 'line',
        yAxisIndex: 1,
        smooth: true,
        symbol: 'none',
        data: props.points.map((point) => point.calls),
        lineStyle: { width: 1.5, color: subtle, type: 'dashed' },
        itemStyle: { color: subtle },
      },
    ],
    // 全局文字颜色
    textStyle: { color: fg },
  }
}

// 渲染图表：仅在实例存在时执行
function render(): void {
  if (chart === null) return
  // 只在第一次真正画出数据时播放入场动画；空数据阶段不占掉这次动画，
  // 之后轮询/切换粒度一律禁掉动画，避免“数据一刷新整图重播”。
  const hasData = props.points.length > 0
  chart.setOption(buildOption(!hasRendered && hasData), true)
  // 只要画出过数据，就标记已渲染过
  if (hasData) hasRendered = true
}

// 挂载：初始化图表与尺寸观察
onMounted(() => {
  // 容器不存在则跳过
  if (host.value === null) return
  // 初始化 ECharts 实例
  chart = echarts.init(host.value)
  // 首次渲染
  render()
  // 尺寸变化时调用 resize 自适应
  observer = new ResizeObserver(() => chart?.resize())
  observer.observe(host.value)
})

// 数据或粒度变化时重新渲染（deep 监听数组内容）
watch(() => [props.points, props.granularity], render, { deep: true })

// 卸载：断开观察器并销毁图表
// 数据大屏与实时推荐--1：卸载时释放图表和尺寸观察器。
onBeforeUnmount(() => {
  observer?.disconnect()
  chart?.dispose()
  chart = null
})
</script>

<template>
  <!-- 图表容器 -->
  <div class="trend-chart">
    <!-- ECharts 画布挂载点 -->
    <div ref="host" class="trend-chart__canvas" />
    <!-- 加载遮罩 -->
    <div v-if="loading" class="trend-chart__mask">加载中…</div>
    <!-- 空数据遮罩 -->
    <div v-else-if="points.length === 0" class="trend-chart__mask">暂无数据</div>
  </div>
</template>

<style scoped>
/* 图表容器：固定高度，遮罩相对定位 */
.trend-chart {
  position: relative;
  width: 100%;
  height: 300px;
}

/* 画布：撑满容器 */
.trend-chart__canvas {
  width: 100%;
  height: 100%;
}

/* 遮罩：覆盖画布居中显示文字，半透明背景 */
.trend-chart__mask {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  font-size: 13px;
  color: var(--fg-subtle);
  background: color-mix(in srgb, var(--bg) 72%, transparent);
}
</style>
