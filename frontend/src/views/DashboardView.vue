<!-- 仪表盘--前端：用户用量、排名趋势与 ECharts 数据大屏。 -->
<script setup lang="ts">
// Vue 组合式 API
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
// 大屏各子组件
import DashboardCard from '../components/dashboard/DashboardCard.vue'
import MyUsageDetail from '../components/dashboard/MyUsageDetail.vue'
// 仪表盘--前端：TokenTrendChart 使用 ECharts 展示数据大屏图表。
import TokenTrendChart from '../components/dashboard/TokenTrendChart.vue'
import UserDetailPanel from '../components/dashboard/UserDetailPanel.vue'
import UserRankTable from '../components/dashboard/UserRankTable.vue'
import UsageBar from '../components/dashboard/UsageBar.vue'
// 大屏接口（管理员全站 + 个人）
import { dashboardApi, myDashboardApi } from '../api/dashboard'
// 登录态 store：判断是否管理员
import { useAuthStore } from '../stores/auth'
// 大屏数据类型
import type {
  DashboardOverview,   // 顶部汇总
  DashboardTrend,      // 趋势
  DashboardUserDetail, // 用户详情
  DashboardUserRow,    // 用户排行行
  TrendGranularity,    // 时间粒度
  UserSort,            // 排序字段
} from '../types/dashboard'
// 格式化工具
import { formatBytes, formatClock, formatTokens } from '../utils/dashboard'

// 可选的自动刷新间隔（秒）
const INTERVALS = [15, 30, 60]
// 各粒度的默认范围：日 30 天、周 12 周、月 12 个月
const RANGE: Record<TrendGranularity, number> = { day: 30, week: 12, month: 12 }
// 粒度切换选项
const GRANULARITIES: { key: TrendGranularity; label: string }[] = [
  { key: 'day', label: '日' },
  { key: 'week', label: '周' },
  { key: 'month', label: '月' },
]

// 各块数据状态
const overview = ref<DashboardOverview | null>(null) // 顶部汇总
const users = ref<DashboardUserRow[]>([])            // 用户列表
const trend = ref<DashboardTrend | null>(null)       // 趋势
const detail = ref<DashboardUserDetail | null>(null) // 详情
const selected = ref<DashboardUserRow | null>(null)  // 选中的用户（管理员）

// 登录态 store
const auth = useAuthStore()
/** 管理员看全站与排行；普通用户只看自己的数据（后端个人接口强制限定为本人）。 */
const isAdmin = computed(() => auth.user?.roles.includes('ROLE_ADMIN') === true)

// 查询参数状态
const keyword = ref('')                       // 搜索关键字
const sort = ref<UserSort>('token')           // 排序字段
const order = ref<'asc' | 'desc'>('desc')     // 排序方向
const granularity = ref<TrendGranularity>('day') // 趋势粒度

// 加载与错误状态
const loading = ref(false)         // 整体加载态
const detailLoading = ref(false)   // 详情加载态
const error = ref('')              // 错误信息
const lastUpdated = ref('—')       // 最近成功刷新时间

/** 断流静默定格：连续两个刷新周期都没有成功拿到新数据时，明确提示数据可能已过期。 */
const stale = ref(false)            // 是否进入过期提示态
const consecutiveFailures = ref(0)  // 连续失败计数
const STALE_AFTER_FAILURES = 2      // 连续失败多少次判定为过期

// 自动刷新控制
const autoRefresh = ref(true)       // 是否自动刷新
const intervalSeconds = ref(30)     // 刷新间隔（秒）
let timer: number | null = null     // 定时器句柄

// Token 使用百分比：额度为 0 时按 0，否则钳到 100
const tokenPercent = computed(() => {
  const value = overview.value
  if (value === null || value.tokenQuota === 0) return 0
  return Math.min((value.tokenUsed * 100) / value.tokenQuota, 100)
})

// 存储使用百分比：同上
const storagePercent = computed(() => {
  const value = overview.value
  if (value === null || value.storageQuota === 0) return 0
  return Math.min((value.storageUsed * 100) / value.storageQuota, 100)
})

// 趋势卡副标题：选中用户时显示该用户，否则显示全站/我的范围
const trendSubtitle = computed(() => {
  if (selected.value !== null) return `当前仅看 ${selected.value.nickname ?? selected.value.username}`
  // 按粒度拼范围文字
  const rangeText = granularity.value === 'day' ? '最近 30 天'
    : granularity.value === 'week' ? '最近 12 周' : '最近 12 个月'
  return isAdmin.value ? `全站 · ${rangeText}` : `我的用量 · ${rangeText}`
})

/** 个人视角第 4 张卡片的脚注：最近一次调用时间（没有记录时给引导）。 */
const lastCallText = computed(() => {
  // 取最近一条调用
  const latest = detail.value?.recent?.[0]
  if (latest === undefined) return '还没有调用记录'
  // 截取 月-日 时:分 展示
  const time = latest.createdAt.length >= 16 ? latest.createdAt.slice(5, 16) : latest.createdAt
  return `最近一次：${time}`
})

// 加载顶部汇总：管理员走全站接口，普通用户走个人接口
async function loadOverview(): Promise<void> {
  overview.value = isAdmin.value
    ? await dashboardApi.overview()
    : await myDashboardApi.overview()
}

// 加载用户列表：普通用户没有“他人排行”这份数据
async function loadUsers(): Promise<void> {
  // 普通用户直接跳过
  if (!isAdmin.value) return
  users.value = await dashboardApi.users({ keyword: keyword.value, sort: sort.value, order: order.value })
}

// 加载趋势：管理员可带选中用户，普通用户只看本人
async function loadTrend(): Promise<void> {
  trend.value = isAdmin.value
    ? await dashboardApi.trend({
        granularity: granularity.value,
        range: RANGE[granularity.value],
        userId: selected.value?.userId ?? null,
      })
    : await myDashboardApi.trend({ granularity: granularity.value, range: RANGE[granularity.value] })
}

// 加载个人详情（仅普通用户）
async function loadPersonalDetail(): Promise<void> {
  // 管理员不走此分支
  if (isAdmin.value) return
  detailLoading.value = true
  try {
    detail.value = await myDashboardApi.detail()
  } catch (caught) {
    // 失败清空并提示
    detail.value = null
    error.value = caught instanceof Error ? caught.message : '用量明细加载失败'
  } finally {
    detailLoading.value = false
  }
}

// 加载指定用户详情（管理员）
async function loadDetail(userId: number): Promise<void> {
  detailLoading.value = true
  try {
    detail.value = await dashboardApi.userDetail(userId)
  } catch (caught) {
    detail.value = null
    error.value = caught instanceof Error ? caught.message : '用户详情加载失败'
  } finally {
    detailLoading.value = false
  }
}

/** 全量刷新：三块数据并发拉取，任一失败保留旧值并提示，不整屏报错。 */
async function refreshAll(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    // 并发加载汇总、用户、趋势
    await Promise.all([loadOverview(), loadUsers(), loadTrend()])
    if (isAdmin.value) {
      // 自动刷新期间若正开着某个用户详情，同步更新该行与详情，避免展示过期额度
      const current = selected.value
      if (current !== null) {
        // 从最新列表里找同名用户更新选中行
        selected.value = users.value.find((row) => row.userId === current.userId) ?? current
        await loadDetail(current.userId)
      }
    } else {
      // 普通用户刷新个人详情
      await loadPersonalDetail()
    }
    // 记录成功时间并复位过期状态
    lastUpdated.value = formatClock(new Date())
    consecutiveFailures.value = 0
    stale.value = false
  } catch (caught) {
    // 失败保留旧值，累加失败计数
    error.value = caught instanceof Error ? caught.message : '数据加载失败'
    consecutiveFailures.value += 1
    // 失败后旧数字仍留在屏上，连续两次没拿到新数据就显式标记过期，避免“静默定格”。
    if (consecutiveFailures.value >= STALE_AFTER_FAILURES) {
      stale.value = true
    }
  } finally {
    loading.value = false
  }
}

// 选中/取消选中用户
async function selectUser(userId: number): Promise<void> {
  // 再次点击已选中项视为取消
  if (selected.value?.userId === userId) {
    clearSelection()
    return
  }
  // 更新选中行
  selected.value = users.value.find((row) => row.userId === userId) ?? null
  // 同时刷新趋势与详情
  await Promise.all([loadTrend(), loadDetail(userId)])
}

// 清除选中，回到全站视图
async function clearSelection(): Promise<void> {
  selected.value = null
  detail.value = null
  await loadTrend()
}

// 搜索防抖：避免每个按键都打一次接口
let searchTimer: number | null = null
watch(keyword, () => {
  // 清掉上一个定时器
  if (searchTimer !== null) window.clearTimeout(searchTimer)
  // 300ms 后执行加载
  searchTimer = window.setTimeout(() => {
    void loadUsers().catch((caught: unknown) => {
      error.value = caught instanceof Error ? caught.message : '用户列表加载失败'
    })
  }, 300)
})

// 排序变化时重新加载用户列表
watch([sort, order], () => {
  void loadUsers().catch((caught: unknown) => {
    error.value = caught instanceof Error ? caught.message : '用户列表加载失败'
  })
})

// 粒度变化时重新加载趋势
watch(granularity, () => {
  void loadTrend().catch((caught: unknown) => {
    error.value = caught instanceof Error ? caught.message : '趋势数据加载失败'
  })
})

// 停止自动刷新定时器
function stopTimer(): void {
  if (timer !== null) {
    window.clearInterval(timer)
    timer = null
  }
}

// 启动自动刷新定时器
function startTimer(): void {
  // 先清掉旧定时器
  stopTimer()
  // 未开启自动刷新则不启动
  if (!autoRefresh.value) return
  timer = window.setInterval(() => {
    // 页面不可见时跳过刷新，省流量
    if (document.visibilityState === 'hidden') return
    void refreshAll()
  }, intervalSeconds.value * 1000)
}

// 自动刷新开关或间隔变化时重启定时器
watch([autoRefresh, intervalSeconds], startTimer)

// 挂载：首次全量刷新并启动定时器
onMounted(() => {
  void refreshAll()
  startTimer()
})

// 卸载：清理定时器
onBeforeUnmount(stopTimer)
</script>

<template>
  <div class="dash">
    <!-- 页面头部 -->
    <header class="dash__head">
      <div class="dash__intro">
        <!-- 眉标：管理员与普通用户文案不同 -->
        <p class="dash__eyebrow">{{ isAdmin ? 'AI Review · 全站资源观测' : 'AI Review · 我的资源' }}</p>
        <h1 class="dash__title">{{ isAdmin ? '用量统计' : '我的用量统计' }}</h1>

      </div>

      <!-- 操作区：自动刷新开关、间隔、更新时间、手动刷新 -->
      <div class="dash__actions">
        <label class="dash__toggle">
          <input v-model="autoRefresh" type="checkbox" />
          <span>自动刷新</span>
        </label>
        <!-- 刷新间隔下拉：未开启自动刷新时禁用 -->
        <select v-model.number="intervalSeconds" class="dash__select" :disabled="!autoRefresh" aria-label="刷新间隔">
          <option v-for="seconds in INTERVALS" :key="seconds" :value="seconds">{{ seconds }} 秒</option>
        </select>
        <!-- 最近更新时间 -->
        <span class="dash__updated">更新于 {{ lastUpdated }}</span>
        <!-- 手动刷新按钮 -->
        <button type="button" class="dash__refresh" :disabled="loading" @click="refreshAll">
          {{ loading ? '刷新中…' : '立即刷新' }}
        </button>
      </div>
    </header>

    <!-- 错误提示 -->
    <p v-if="error !== ''" class="dash__error">{{ error }}</p>
    <!-- 过期提示：连续失败时显式提醒 -->
    <p v-if="stale" class="dash__stale" role="alert">
      数据可能已过期：连续 {{ consecutiveFailures }} 次刷新失败，当前展示的是上次成功的数据
      （更新于 {{ lastUpdated }}），可点「立即刷新」重试。
    </p>

    <!-- KPI 卡片区 -->
    <section class="dash__kpis" aria-label="资源总览">
      <!-- 累计 Token 消耗 -->
      <article class="kpi">
        <p class="kpi__label">累计 Token 消耗</p>
        <p class="kpi__value">{{ overview === null ? '—' : formatTokens(overview.tokenUsed) }}</p>
        <UsageBar :percent="tokenPercent" />
        <p class="kpi__foot">
          总额度 {{ overview === null ? '—' : formatTokens(overview.tokenQuota) }} ·
          剩余 {{ overview === null ? '—' : formatTokens(overview.tokenRemaining) }}
        </p>
      </article>

      <!-- 存储空间占用 -->
      <article class="kpi">
        <p class="kpi__label">存储空间占用</p>
        <p class="kpi__value">{{ overview === null ? '—' : formatBytes(overview.storageUsed) }}</p>
        <UsageBar :percent="storagePercent" />
        <p class="kpi__foot">
          总限额 {{ overview === null ? '—' : formatBytes(overview.storageQuota) }} ·
          剩余 {{ overview === null ? '—' : formatBytes(overview.storageRemaining) }}
        </p>
      </article>

      <!-- 今日 Token -->
      <article class="kpi">
        <p class="kpi__label">今日 Token</p>
        <p class="kpi__value">{{ overview === null ? '—' : formatTokens(overview.todayTokens) }}</p>
        <p class="kpi__foot kpi__foot--loose">
          今日调用 {{ overview === null ? '—' : overview.todayCalls }} 次
        </p>
      </article>

      <!-- 第四张卡：管理员显示活跃用户，普通用户显示累计调用 -->
      <article class="kpi">
        <p class="kpi__label">{{ isAdmin ? '活跃用户' : '累计调用次数' }}</p>
        <p class="kpi__value">
          <template v-if="isAdmin">
            <!-- 活跃用户 / 总用户 -->
            {{ overview === null ? '—' : overview.activeUsers }}
            <span class="kpi__suffix">/ {{ overview === null ? '—' : overview.userCount }}</span>
          </template>
          <template v-else>
            <!-- 累计调用次数 -->
            {{ overview === null ? '—' : overview.totalCalls }}
            <span class="kpi__suffix">次</span>
          </template>
        </p>
        <p class="kpi__foot kpi__foot--loose">
          {{ isAdmin
            ? `累计调用 ${overview === null ? '—' : overview.totalCalls} 次`
            : lastCallText }}
        </p>
      </article>
    </section>

    <!-- 主网格：趋势卡 + 排行/明细卡（普通用户单列） -->
    <section class="dash__grid" :class="{ 'dash__grid--single': !isAdmin }">
      <!-- 趋势卡 -->
      <DashboardCard title="Token 消耗趋势" :subtitle="trendSubtitle" class="dash__trend">
        <template #extra>
          <!-- 粒度切换 -->
          <div class="seg" role="tablist" aria-label="时间粒度">
            <button
              v-for="item in GRANULARITIES"
              :key="item.key"
              type="button"
              role="tab"
              class="seg__item"
              :class="{ 'is-active': granularity === item.key }"
              :aria-selected="granularity === item.key"
              @click="granularity = item.key"
            >
              {{ item.label }}
            </button>
          </div>
          <!-- 选中某用户时显示“看全部” -->
          <button
            v-if="isAdmin && selected !== null"
            type="button"
            class="dash__clear"
            @click="clearSelection"
          >
            看全部
          </button>
        </template>

        <!-- 趋势图 -->
        <TokenTrendChart
          :points="trend?.points ?? []"
          :granularity="granularity"
          :loading="loading"
        />
        <!-- 趋势脚注 -->
        <p class="dash__hint">
          <template v-if="trend !== null && trend.totalTokens === 0">
            <!-- 无数据时的引导文案 -->
            {{ isAdmin
              ? '还没有调用记录：去「问答」提几个问题，或用管理员「测试连通性」触发一次调用，数据会实时出现在这里。'
              : '你还没有调用记录：去「问答」提几个问题，数据会实时出现在这里。' }}
          </template>
          <template v-else>
            <!-- 合计信息 -->
            合计 {{ trend === null ? '—' : formatTokens(trend.totalTokens) }} Tokens ·
            {{ trend === null ? '—' : trend.totalCalls }} 次调用
          </template>
        </p>
      </DashboardCard>

      <!-- 用户排行卡（仅管理员） -->
      <DashboardCard title="用户排行" subtitle="按用量排序 · 点击查看详情" class="dash__rank" v-if="isAdmin">
        <template #extra>
          <!-- 搜索框 -->
          <input
            v-model="keyword"
            type="search"
            class="dash__search"
            placeholder="搜索用户"
            aria-label="搜索用户"
          />
        </template>

        <!-- 排行表 -->
        <UserRankTable
          :rows="users"
          :sort="sort"
          :order="order"
          :selected-id="selected?.userId ?? null"
          :loading="loading"
          @update:sort="sort = $event"
          @update:order="order = $event"
          @select="selectUser"
        />
      </DashboardCard>

      <!-- 普通用户没有排行，改为展示自己的用量明细 -->
      <DashboardCard v-else title="我的用量明细" subtitle="场景分布 · 最近 10 次调用" class="dash__detail">
        <MyUsageDetail :detail="detail" :loading="detailLoading" />
      </DashboardCard>
    </section>

    <!-- 管理员选中用户后的详情抽屉 -->
    <div v-if="isAdmin && selected !== null" class="dash__drawer">
      <!-- 遮罩：点击关闭 -->
      <div class="dash__backdrop" @click="clearSelection" />
      <div class="dash__panel">
        <UserDetailPanel :detail="detail" :loading="detailLoading" @close="clearSelection" />
      </div>
    </div>
  </div>
</template>

<style scoped>
/* 页面根：纵向布局，限宽居中 */
.dash {
  display: flex;
  flex-direction: column;
  gap: var(--space-5);
  width: 100%;
  max-width: 1440px;
  margin: 0 auto;
}

/* 头部：标题与操作区分居两侧，可换行 */
.dash__head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: var(--space-4);
}

/* 眉标：大写小字 */
.dash__eyebrow {
  margin: 0 0 6px;
  font-size: 11px;
  letter-spacing: 0.18em;
  text-transform: uppercase;
  color: var(--fg-subtle);
}

/* 页面标题 */
.dash__title {
  margin: 0;
  font-size: 28px;
  letter-spacing: 0.04em;
}

/* 副标题（未使用但保留样式） */
.dash__sub {
  margin: 6px 0 0;
  font-size: 13px;
  color: var(--fg-muted);
}

/* 操作区：横向排列，可换行 */
.dash__actions {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  flex-wrap: wrap;
}

/* 自动刷新开关 */
.dash__toggle {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--fg-muted);
  cursor: pointer;
}

/* 下拉与搜索框共用样式 */
.dash__select,
.dash__search {
  padding: 6px 10px;
  font-size: 12px;
  color: var(--fg);
  background: var(--bg);
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
}

/* 搜索框固定宽度 */
.dash__search {
  width: 160px;
}

/* 更新时间文字：等宽数字 */
.dash__updated {
  font-size: 11px;
  color: var(--fg-subtle);
  font-variant-numeric: tabular-nums;
}

/* 立即刷新按钮 */
.dash__refresh {
  padding: 7px 14px;
  font-size: 12px;
  color: var(--accent-fg);
  background: var(--accent);
  border: 1px solid var(--accent);
  border-radius: var(--radius-sm);
  cursor: pointer;
}

/* 刷新按钮悬停 */
.dash__refresh:hover {
  background: var(--accent-hover);
}

/* 刷新按钮禁用态 */
.dash__refresh:disabled {
  opacity: 0.6;
  cursor: progress;
}

/* 错误提示条 */
.dash__error {
  margin: 0;
  padding: 10px 14px;
  font-size: 12px;
  color: var(--danger);
  background: var(--danger-soft);
  border: 1px solid color-mix(in srgb, var(--danger) 24%, transparent);
  border-radius: var(--radius);
}

/* 过期提示条 */
.dash__stale {
  margin: 0;
  padding: 10px 14px;
  font-size: 12px;
  color: var(--warning, #8a6d1a);
  background: var(--warning-soft, #fdf6e3);
  border: 1px solid color-mix(in srgb, var(--warning, #d4a72c) 30%, transparent);
  border-radius: var(--radius);
}

/* KPI 区：自适应网格 */
.dash__kpis {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: var(--space-4);
}

/* 单张 KPI 卡 */
.kpi {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  padding: var(--space-4) var(--space-5);
  background: var(--bg);
  border: 1px solid var(--border);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-xs);
}

/* KPI 标签 */
.kpi__label {
  margin: 0;
  font-size: 12px;
  letter-spacing: 0.04em;
  color: var(--fg-subtle);
}

/* KPI 主数值 */
.kpi__value {
  margin: 0;
  font-size: 28px;
  font-weight: 600;
  line-height: 1.15;
  font-variant-numeric: tabular-nums;
  color: var(--fg);
}

/* 数值后缀（如“/ 总用户”“次”） */
.kpi__suffix {
  font-size: 14px;
  font-weight: 400;
  color: var(--fg-subtle);
}

/* KPI 脚注 */
.kpi__foot {
  margin: 0;
  font-size: 11px;
  color: var(--fg-subtle);
}

/* 松散的脚注：自动撑到卡片底部 */
.kpi__foot--loose {
  margin-top: auto;
}

/* 主网格：趋势宽 + 排行窄 */
.dash__grid {
  display: grid;
  grid-template-columns: minmax(0, 1.9fr) minmax(320px, 1fr);
  gap: var(--space-4);
}

/* 普通用户没有排行卡，趋势与明细各占整行 */
.dash__grid--single {
  grid-template-columns: minmax(0, 1fr);
}

/* 趋势脚注 */
.dash__hint {
  margin: var(--space-3) 0 0;
  font-size: 11px;
  color: var(--fg-subtle);
  font-variant-numeric: tabular-nums;
}

/* 粒度分段控件 */
.seg {
  display: inline-flex;
  padding: 2px;
  background: var(--bg-soft);
  border-radius: var(--radius-sm);
}

/* 分段按钮 */
.seg__item {
  padding: 4px 10px;
  font-size: 12px;
  color: var(--fg-muted);
  background: transparent;
  border: 0;
  border-radius: 2px;
  cursor: pointer;
}

/* 激活的分段按钮 */
.seg__item.is-active {
  color: var(--fg);
  background: var(--bg);
  box-shadow: var(--shadow-xs);
}

/* “看全部”按钮 */
.dash__clear {
  padding: 4px 10px;
  font-size: 11px;
  color: var(--accent);
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 20%, transparent);
  border-radius: var(--radius-sm);
  cursor: pointer;
}

/* 详情抽屉容器：固定铺满 */
.dash__drawer {
  position: fixed;
  inset: 0;
  z-index: 40;
}

/* 抽屉遮罩 */
.dash__backdrop {
  position: absolute;
  inset: 0;
  background: rgba(31, 27, 22, 0.28);
}

/* 抽屉面板：右侧滑出，可滚动 */
.dash__panel {
  position: absolute;
  top: 0;
  right: 0;
  width: min(400px, 92vw);
  height: 100%;
  padding: var(--space-4);
  background: var(--bg-canvas);
  border-left: 1px solid var(--border);
  overflow-y: auto;
}

/* 窄屏下主网格变单列 */
@media (max-width: 1080px) {
  .dash__grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
