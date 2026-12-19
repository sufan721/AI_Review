<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import DashboardCard from '../components/dashboard/DashboardCard.vue'
import MyUsageDetail from '../components/dashboard/MyUsageDetail.vue'
import TokenTrendChart from '../components/dashboard/TokenTrendChart.vue'
import UserDetailPanel from '../components/dashboard/UserDetailPanel.vue'
import UserRankTable from '../components/dashboard/UserRankTable.vue'
import UsageBar from '../components/dashboard/UsageBar.vue'
import { dashboardApi, myDashboardApi } from '../api/dashboard'
import { useAuthStore } from '../stores/auth'
import type {
  DashboardOverview,
  DashboardTrend,
  DashboardUserDetail,
  DashboardUserRow,
  TrendGranularity,
  UserSort,
} from '../types/dashboard'
import { formatBytes, formatClock, formatTokens } from '../utils/dashboard'

const INTERVALS = [15, 30, 60]
const RANGE: Record<TrendGranularity, number> = { day: 30, week: 12, month: 12 }
const GRANULARITIES: { key: TrendGranularity; label: string }[] = [
  { key: 'day', label: '日' },
  { key: 'week', label: '周' },
  { key: 'month', label: '月' },
]

const overview = ref<DashboardOverview | null>(null)
const users = ref<DashboardUserRow[]>([])
const trend = ref<DashboardTrend | null>(null)
const detail = ref<DashboardUserDetail | null>(null)
const selected = ref<DashboardUserRow | null>(null)

const auth = useAuthStore()
/** 管理员看全站与排行；普通用户只看自己的数据（后端个人接口强制限定为本人）。 */
const isAdmin = computed(() => auth.user?.roles.includes('ROLE_ADMIN') === true)

const keyword = ref('')
const sort = ref<UserSort>('token')
const order = ref<'asc' | 'desc'>('desc')
const granularity = ref<TrendGranularity>('day')

const loading = ref(false)
const detailLoading = ref(false)
const error = ref('')
const lastUpdated = ref('—')

/** 断流静默定格：连续两个刷新周期都没有成功拿到新数据时，明确提示数据可能已过期。 */
const stale = ref(false)
const consecutiveFailures = ref(0)
const STALE_AFTER_FAILURES = 2

const autoRefresh = ref(true)
const intervalSeconds = ref(30)
let timer: number | null = null

const tokenPercent = computed(() => {
  const value = overview.value
  if (value === null || value.tokenQuota === 0) return 0
  return Math.min((value.tokenUsed * 100) / value.tokenQuota, 100)
})

const storagePercent = computed(() => {
  const value = overview.value
  if (value === null || value.storageQuota === 0) return 0
  return Math.min((value.storageUsed * 100) / value.storageQuota, 100)
})

const trendSubtitle = computed(() => {
  if (selected.value !== null) return `当前仅看 ${selected.value.nickname ?? selected.value.username}`
  const rangeText = granularity.value === 'day' ? '最近 30 天'
    : granularity.value === 'week' ? '最近 12 周' : '最近 12 个月'
  return isAdmin.value ? `全站 · ${rangeText}` : `我的用量 · ${rangeText}`
})

/** 个人视角第 4 张卡片的脚注：最近一次调用时间（没有记录时给引导）。 */
const lastCallText = computed(() => {
  const latest = detail.value?.recent?.[0]
  if (latest === undefined) return '还没有调用记录'
  const time = latest.createdAt.length >= 16 ? latest.createdAt.slice(5, 16) : latest.createdAt
  return `最近一次：${time}`
})

async function loadOverview(): Promise<void> {
  overview.value = isAdmin.value
    ? await dashboardApi.overview()
    : await myDashboardApi.overview()
}

async function loadUsers(): Promise<void> {
  // 普通用户没有"他人排行"这份数据，接口也不对外开放
  if (!isAdmin.value) return
  users.value = await dashboardApi.users({ keyword: keyword.value, sort: sort.value, order: order.value })
}

async function loadTrend(): Promise<void> {
  trend.value = isAdmin.value
    ? await dashboardApi.trend({
        granularity: granularity.value,
        range: RANGE[granularity.value],
        userId: selected.value?.userId ?? null,
      })
    : await myDashboardApi.trend({ granularity: granularity.value, range: RANGE[granularity.value] })
}

async function loadPersonalDetail(): Promise<void> {
  if (isAdmin.value) return
  detailLoading.value = true
  try {
    detail.value = await myDashboardApi.detail()
  } catch (caught) {
    detail.value = null
    error.value = caught instanceof Error ? caught.message : '用量明细加载失败'
  } finally {
    detailLoading.value = false
  }
}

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
    await Promise.all([loadOverview(), loadUsers(), loadTrend()])
    if (isAdmin.value) {
      // 自动刷新期间若正开着某个用户详情，同步更新该行与详情，避免展示过期额度
      const current = selected.value
      if (current !== null) {
        selected.value = users.value.find((row) => row.userId === current.userId) ?? current
        await loadDetail(current.userId)
      }
    } else {
      await loadPersonalDetail()
    }
    lastUpdated.value = formatClock(new Date())
    consecutiveFailures.value = 0
    stale.value = false
  } catch (caught) {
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

async function selectUser(userId: number): Promise<void> {
  if (selected.value?.userId === userId) {
    clearSelection()
    return
  }
  selected.value = users.value.find((row) => row.userId === userId) ?? null
  await Promise.all([loadTrend(), loadDetail(userId)])
}

async function clearSelection(): Promise<void> {
  selected.value = null
  detail.value = null
  await loadTrend()
}

// 搜索防抖：避免每个按键都打一次接口
let searchTimer: number | null = null
watch(keyword, () => {
  if (searchTimer !== null) window.clearTimeout(searchTimer)
  searchTimer = window.setTimeout(() => {
    void loadUsers().catch((caught: unknown) => {
      error.value = caught instanceof Error ? caught.message : '用户列表加载失败'
    })
  }, 300)
})

watch([sort, order], () => {
  void loadUsers().catch((caught: unknown) => {
    error.value = caught instanceof Error ? caught.message : '用户列表加载失败'
  })
})

watch(granularity, () => {
  void loadTrend().catch((caught: unknown) => {
    error.value = caught instanceof Error ? caught.message : '趋势数据加载失败'
  })
})

function stopTimer(): void {
  if (timer !== null) {
    window.clearInterval(timer)
    timer = null
  }
}

function startTimer(): void {
  stopTimer()
  if (!autoRefresh.value) return
  timer = window.setInterval(() => {
    if (document.visibilityState === 'hidden') return
    void refreshAll()
  }, intervalSeconds.value * 1000)
}

watch([autoRefresh, intervalSeconds], startTimer)

onMounted(() => {
  void refreshAll()
  startTimer()
})

onBeforeUnmount(stopTimer)
</script>

<template>
  <div class="dash">
    <header class="dash__head">
      <div class="dash__intro">
        <p class="dash__eyebrow">{{ isAdmin ? 'AI Review · 全站资源观测' : 'AI Review · 我的资源' }}</p>
        <h1 class="dash__title">{{ isAdmin ? '用量统计' : '我的用量统计' }}</h1>

      </div>

      <div class="dash__actions">
        <label class="dash__toggle">
          <input v-model="autoRefresh" type="checkbox" />
          <span>自动刷新</span>
        </label>
        <select v-model.number="intervalSeconds" class="dash__select" :disabled="!autoRefresh" aria-label="刷新间隔">
          <option v-for="seconds in INTERVALS" :key="seconds" :value="seconds">{{ seconds }} 秒</option>
        </select>
        <span class="dash__updated">更新于 {{ lastUpdated }}</span>
        <button type="button" class="dash__refresh" :disabled="loading" @click="refreshAll">
          {{ loading ? '刷新中…' : '立即刷新' }}
        </button>
      </div>
    </header>

    <p v-if="error !== ''" class="dash__error">{{ error }}</p>
    <p v-if="stale" class="dash__stale" role="alert">
      数据可能已过期：连续 {{ consecutiveFailures }} 次刷新失败，当前展示的是上次成功的数据
      （更新于 {{ lastUpdated }}），可点「立即刷新」重试。
    </p>

    <section class="dash__kpis" aria-label="资源总览">
      <article class="kpi">
        <p class="kpi__label">累计 Token 消耗</p>
        <p class="kpi__value">{{ overview === null ? '—' : formatTokens(overview.tokenUsed) }}</p>
        <UsageBar :percent="tokenPercent" />
        <p class="kpi__foot">
          总额度 {{ overview === null ? '—' : formatTokens(overview.tokenQuota) }} ·
          剩余 {{ overview === null ? '—' : formatTokens(overview.tokenRemaining) }}
        </p>
      </article>

      <article class="kpi">
        <p class="kpi__label">存储空间占用</p>
        <p class="kpi__value">{{ overview === null ? '—' : formatBytes(overview.storageUsed) }}</p>
        <UsageBar :percent="storagePercent" />
        <p class="kpi__foot">
          总限额 {{ overview === null ? '—' : formatBytes(overview.storageQuota) }} ·
          剩余 {{ overview === null ? '—' : formatBytes(overview.storageRemaining) }}
        </p>
      </article>

      <article class="kpi">
        <p class="kpi__label">今日 Token</p>
        <p class="kpi__value">{{ overview === null ? '—' : formatTokens(overview.todayTokens) }}</p>
        <p class="kpi__foot kpi__foot--loose">
          今日调用 {{ overview === null ? '—' : overview.todayCalls }} 次
        </p>
      </article>

      <article class="kpi">
        <p class="kpi__label">{{ isAdmin ? '活跃用户' : '累计调用次数' }}</p>
        <p class="kpi__value">
          <template v-if="isAdmin">
            {{ overview === null ? '—' : overview.activeUsers }}
            <span class="kpi__suffix">/ {{ overview === null ? '—' : overview.userCount }}</span>
          </template>
          <template v-else>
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

    <section class="dash__grid" :class="{ 'dash__grid--single': !isAdmin }">
      <DashboardCard title="Token 消耗趋势" :subtitle="trendSubtitle" class="dash__trend">
        <template #extra>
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
          <button
            v-if="isAdmin && selected !== null"
            type="button"
            class="dash__clear"
            @click="clearSelection"
          >
            看全部
          </button>
        </template>

        <TokenTrendChart
          :points="trend?.points ?? []"
          :granularity="granularity"
          :loading="loading"
        />
        <p class="dash__hint">
          <template v-if="trend !== null && trend.totalTokens === 0">
            {{ isAdmin
              ? '还没有调用记录：去「问答」提几个问题，或用管理员「测试连通性」触发一次调用，数据会实时出现在这里。'
              : '你还没有调用记录：去「问答」提几个问题，数据会实时出现在这里。' }}
          </template>
          <template v-else>
            合计 {{ trend === null ? '—' : formatTokens(trend.totalTokens) }} Tokens ·
            {{ trend === null ? '—' : trend.totalCalls }} 次调用
          </template>
        </p>
      </DashboardCard>

      <DashboardCard title="用户排行" subtitle="按用量排序 · 点击查看详情" class="dash__rank" v-if="isAdmin">
        <template #extra>
          <input
            v-model="keyword"
            type="search"
            class="dash__search"
            placeholder="搜索用户"
            aria-label="搜索用户"
          />
        </template>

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

      <!-- 普通用户没有排行，改为左右两栏展示自己的场景分布与最近调用 -->
      <DashboardCard v-else title="我的用量明细" subtitle="场景分布 · 最近 10 次调用" class="dash__detail">
        <MyUsageDetail :detail="detail" :loading="detailLoading" />
      </DashboardCard>
    </section>

    <div v-if="isAdmin && selected !== null" class="dash__drawer">
      <div class="dash__backdrop" @click="clearSelection" />
      <div class="dash__panel">
        <UserDetailPanel :detail="detail" :loading="detailLoading" @close="clearSelection" />
      </div>
    </div>
  </div>
</template>

<style scoped>
.dash {
  display: flex;
  flex-direction: column;
  gap: var(--space-5);
  width: 100%;
  max-width: 1440px;
  margin: 0 auto;
}

.dash__head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: var(--space-4);
}

.dash__eyebrow {
  margin: 0 0 6px;
  font-size: 11px;
  letter-spacing: 0.18em;
  text-transform: uppercase;
  color: var(--fg-subtle);
}

.dash__title {
  margin: 0;
  font-size: 28px;
  letter-spacing: 0.04em;
}

.dash__sub {
  margin: 6px 0 0;
  font-size: 13px;
  color: var(--fg-muted);
}

.dash__actions {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  flex-wrap: wrap;
}

.dash__toggle {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--fg-muted);
  cursor: pointer;
}

.dash__select,
.dash__search {
  padding: 6px 10px;
  font-size: 12px;
  color: var(--fg);
  background: var(--bg);
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
}

.dash__search {
  width: 160px;
}

.dash__updated {
  font-size: 11px;
  color: var(--fg-subtle);
  font-variant-numeric: tabular-nums;
}

.dash__refresh {
  padding: 7px 14px;
  font-size: 12px;
  color: var(--accent-fg);
  background: var(--accent);
  border: 1px solid var(--accent);
  border-radius: var(--radius-sm);
  cursor: pointer;
}

.dash__refresh:hover {
  background: var(--accent-hover);
}

.dash__refresh:disabled {
  opacity: 0.6;
  cursor: progress;
}

.dash__error {
  margin: 0;
  padding: 10px 14px;
  font-size: 12px;
  color: var(--danger);
  background: var(--danger-soft);
  border: 1px solid color-mix(in srgb, var(--danger) 24%, transparent);
  border-radius: var(--radius);
}

.dash__stale {
  margin: 0;
  padding: 10px 14px;
  font-size: 12px;
  color: var(--warning, #8a6d1a);
  background: var(--warning-soft, #fdf6e3);
  border: 1px solid color-mix(in srgb, var(--warning, #d4a72c) 30%, transparent);
  border-radius: var(--radius);
}

.dash__kpis {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: var(--space-4);
}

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

.kpi__label {
  margin: 0;
  font-size: 12px;
  letter-spacing: 0.04em;
  color: var(--fg-subtle);
}

.kpi__value {
  margin: 0;
  font-size: 28px;
  font-weight: 600;
  line-height: 1.15;
  font-variant-numeric: tabular-nums;
  color: var(--fg);
}

.kpi__suffix {
  font-size: 14px;
  font-weight: 400;
  color: var(--fg-subtle);
}

.kpi__foot {
  margin: 0;
  font-size: 11px;
  color: var(--fg-subtle);
}

.kpi__foot--loose {
  margin-top: auto;
}

.dash__grid {
  display: grid;
  grid-template-columns: minmax(0, 1.9fr) minmax(320px, 1fr);
  gap: var(--space-4);
}

/* 普通用户没有排行卡，趋势与明细各占整行 */
.dash__grid--single {
  grid-template-columns: minmax(0, 1fr);
}

.dash__hint {
  margin: var(--space-3) 0 0;
  font-size: 11px;
  color: var(--fg-subtle);
  font-variant-numeric: tabular-nums;
}

.seg {
  display: inline-flex;
  padding: 2px;
  background: var(--bg-soft);
  border-radius: var(--radius-sm);
}

.seg__item {
  padding: 4px 10px;
  font-size: 12px;
  color: var(--fg-muted);
  background: transparent;
  border: 0;
  border-radius: 2px;
  cursor: pointer;
}

.seg__item.is-active {
  color: var(--fg);
  background: var(--bg);
  box-shadow: var(--shadow-xs);
}

.dash__clear {
  padding: 4px 10px;
  font-size: 11px;
  color: var(--accent);
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 20%, transparent);
  border-radius: var(--radius-sm);
  cursor: pointer;
}

.dash__drawer {
  position: fixed;
  inset: 0;
  z-index: 40;
}

.dash__backdrop {
  position: absolute;
  inset: 0;
  background: rgba(31, 27, 22, 0.28);
}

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

@media (max-width: 1080px) {
  .dash__grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
