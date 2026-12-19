<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import * as echarts from 'echarts/core'
import type { EChartsCoreOption, EChartsType } from 'echarts/core'
import { LineChart } from 'echarts/charts'
import { GridComponent, TooltipComponent, LegendComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import type { DashboardTrendPoint } from '../../types/dashboard'
import { formatTokens } from '../../utils/dashboard'

echarts.use([LineChart, GridComponent, TooltipComponent, LegendComponent, CanvasRenderer])

const props = defineProps<{
  points: DashboardTrendPoint[]
  granularity: 'day' | 'week' | 'month'
  loading: boolean
}>()

const host = ref<HTMLDivElement | null>(null)
let chart: EChartsType | null = null
let observer: ResizeObserver | null = null
/** 只在首次渲染播放入场动画；后续轮询更新禁掉动画，避免数据一刷新就整图重播。 */
let hasRendered = false

/** 主题色从 CSS 变量读取，保证图表与项目暖色体系一致，不在这里写死色值。 */
function token(name: string, fallback: string): string {
  const value = getComputedStyle(document.documentElement).getPropertyValue(name).trim()
  return value === '' ? fallback : value
}

function buildOption(animate: boolean): EChartsCoreOption {
  const accent = token('--accent', '#2c5570')
  const subtle = token('--fg-subtle', '#7b7266')
  const border = token('--border', '#e5ded1')
  const fg = token('--fg', '#1f1b16')

  return {
    animation: animate,
    animationDuration: animate ? 600 : 0,
    animationDurationUpdate: animate ? 300 : 0,
    grid: { left: 8, right: 8, top: 32, bottom: 4, containLabel: true },
    tooltip: {
      trigger: 'axis',
      backgroundColor: 'rgba(31,27,22,0.92)',
      borderWidth: 0,
      textStyle: { color: '#fdfbf7', fontSize: 12 },
      formatter: (params: unknown) => {
        const rows = params as { axisValue: string; seriesName: string; value: number }[]
        if (rows.length === 0) return ''
        const head = `<div style="margin-bottom:4px">${rows[0].axisValue}</div>`
        const body = rows
          .map((row) => `${row.seriesName}：<b>${formatTokens(row.value)}</b>`)
          .join('<br/>')
        return head + body
      },
    },
    legend: {
      top: 0,
      right: 0,
      itemWidth: 10,
      itemHeight: 10,
      textStyle: { color: subtle, fontSize: 11 },
    },
    xAxis: {
      type: 'category',
      boundaryGap: false,
      data: props.points.map((point) => point.label),
      axisLine: { lineStyle: { color: border } },
      axisTick: { show: false },
      axisLabel: {
        color: subtle,
        fontSize: 11,
        formatter: (value: string) => {
          if (props.granularity === 'month') return value
          return value.slice(5)
        },
      },
    },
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
    series: [
      {
        name: 'Token 消耗',
        type: 'line',
        smooth: true,
        symbol: 'circle',
        symbolSize: 6,
        showSymbol: props.points.length <= 32,
        data: props.points.map((point) => point.tokens),
        lineStyle: { width: 2.5, color: accent },
        itemStyle: { color: accent },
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
    textStyle: { color: fg },
  }
}

function render(): void {
  if (chart === null) return
  // 只在第一次真正画出数据时播放入场动画；空数据阶段不占掉这次动画，
  // 之后轮询/切换粒度一律禁掉动画，避免“数据一刷新整图重播”。
  const hasData = props.points.length > 0
  chart.setOption(buildOption(!hasRendered && hasData), true)
  if (hasData) hasRendered = true
}

onMounted(() => {
  if (host.value === null) return
  chart = echarts.init(host.value)
  render()
  observer = new ResizeObserver(() => chart?.resize())
  observer.observe(host.value)
})

watch(() => [props.points, props.granularity], render, { deep: true })

onBeforeUnmount(() => {
  observer?.disconnect()
  chart?.dispose()
  chart = null
})
</script>

<template>
  <div class="trend-chart">
    <div ref="host" class="trend-chart__canvas" />
    <div v-if="loading" class="trend-chart__mask">加载中…</div>
    <div v-else-if="points.length === 0" class="trend-chart__mask">暂无数据</div>
  </div>
</template>

<style scoped>
.trend-chart {
  position: relative;
  width: 100%;
  height: 300px;
}

.trend-chart__canvas {
  width: 100%;
  height: 100%;
}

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
