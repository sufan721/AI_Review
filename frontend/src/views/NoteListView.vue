<!-- 笔记--前端：笔记列表、置顶、归档、筛选与全文检索入口。 -->
<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { noteApi } from '../api/note'
import NoteCalendar from '../components/note/NoteCalendar.vue'
import NoteItem from '../components/note/NoteItem.vue'
import TimePanel from '../components/note/TimePanel.vue'
import TodayTasks from '../components/note/TodayTasks.vue'
import { useNotesStore } from '../stores/notes'
import type { NoteSummary } from '../types/note'
import { noteDateKey } from '../utils/noteCalendar'

type Scope = 'active' | 'archived'

const CALENDAR_PAGE_SIZE = 100

const notes = useNotesStore()
const router = useRouter()

const scope = ref<Scope>('active')
const error = ref('')
const calendarNotes = ref<NoteSummary[]>([])
const selectedDate = ref<string | null>(null)
const searchInput = ref(notes.query.keyword ?? '')
const hasSearch = computed(() => (notes.query.keyword ?? '') !== '')

// 搜索词存在 Pinia store 里、会跨路由保留；输入框是组件本地状态。重新进入列表页时
// 必须回填 store 中的关键词，否则会出现“输入框为空但仍在搜索、清除按钮/高亮还在”。
watch(
  () => notes.query.keyword,
  (keyword) => {
    searchInput.value = keyword ?? ''
  },
)

const totalPages = computed(() => Math.max(1, Math.ceil(notes.total / (notes.query.size ?? 20))))
const currentPage = computed(() => notes.query.page ?? 1)
const visibleNotes = computed(() => {
  const date = selectedDate.value
  if (date === null) return notes.list
  return calendarNotes.value.filter((note) => noteDateKey(note.createdAt) === date)
})

/** 日历需要整月标记，不受列表分页影响；按后端允许的最大页大小逐页取回。 */
async function refreshCalendar(): Promise<void> {
  const isArchived = scope.value === 'archived'
  try {
    const first = await noteApi.list({ isArchived, page: 1, size: CALENDAR_PAGE_SIZE })
    const collected = [...first.records]
    const pages = Math.ceil(first.total / CALENDAR_PAGE_SIZE)
    for (let page = 2; page <= pages; page += 1) {
      const next = await noteApi.list({ isArchived, page, size: CALENDAR_PAGE_SIZE })
      collected.push(...next.records)
    }
    calendarNotes.value = collected
  } catch {
    calendarNotes.value = []
  }
}

async function load(): Promise<void> {
  error.value = ''
  try {
    await notes.fetchList({ isArchived: scope.value === 'archived' })
    await refreshCalendar()
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '笔记加载失败'
  }
}

const firstLoadDone = ref(false)

onMounted(async () => {
  await load()
  firstLoadDone.value = true
})

async function changeScope(next: Scope): Promise<void> {
  // 点当前已激活的 tab 不重复拉数据，避免无谓的加载态闪动
  if (next === scope.value && selectedDate.value === null) return
  scope.value = next
  selectedDate.value = null
  await load()
  firstLoadDone.value = true
}

// 笔记搜索--前端：按关键词查询笔记列表。
// 数据搜索--前端：提交全文搜索关键词并展示结果。
async function submitSearch(): Promise<void> {
  const keyword = searchInput.value.trim()
  error.value = ''
  try {
    await notes.fetchList({ keyword: keyword === '' ? undefined : keyword, page: 1 })
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '搜索失败'
  }
}

function clearSearch(): void {
  searchInput.value = ''
  void submitSearch()
}

/**
 * 浏览器自带的 ✕（type=search）只清空文本、不触发 submit，列表会停留在上一次
 * 的搜索结果上，看起来像「笔记消失了」。文本被清空且仍处于搜索态时补一次查询。
 */
function onSearchInput(): void {
  if (searchInput.value.trim() === '' && hasSearch.value) {
    void submitSearch()
  }
}

async function goToPage(page: number): Promise<void> {
  if (page < 1 || page > totalPages.value) return
  error.value = ''
  try {
    await notes.fetchList({ page })
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '笔记加载失败'
  }
}

async function run(action: () => Promise<void>): Promise<void> {
  error.value = ''
  try {
    await action()
    await refreshCalendar()
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '操作失败'
  }
}

function selectDate(date: string | null): void {
  selectedDate.value = date
}

function open(id: number): void {
  const keyword = (notes.query.keyword ?? '').trim()
  void router.push({
    name: 'note-edit',
    params: { id: String(id) },
    query: keyword === '' ? {} : { highlight: keyword },
  })
}

async function remove(note: NoteSummary): Promise<void> {
  const label = note.title === '' ? '无标题' : note.title
  if (!window.confirm(`删除《${label}》？该操作不可撤销。`)) return
  await run(() => notes.remove(note.id))
}

const reindexingIds = ref<number[]>([])

async function indexNote(id: number): Promise<void> {
  // 索引是异步的：期间禁用该按钮并显示「正在加入索引中…」，同时挡住重复点击
  if (reindexingIds.value.includes(id)) return
  reindexingIds.value = [...reindexingIds.value, id]
  try {
    await run(async () => {
      await notes.reindex(id)
      // 轮询到终态后再刷新列表，让状态灯及时变色
      for (let attempt = 0; attempt < 20; attempt += 1) {
        await new Promise((resolve) => setTimeout(resolve, 500))
        const note = await noteApi.detail(id)
        if (note.indexStatus !== 'PENDING') break
      }
      await notes.fetchList()
    })
  } finally {
    reindexingIds.value = reindexingIds.value.filter((value) => value !== id)
  }
}
</script>

<template>
  <section class="page">
    <div class="layout">
      <div class="rail">
        <TodayTasks />
        <div class="col">
          <TimePanel />
          <NoteCalendar :notes="calendarNotes" :selected="selectedDate" @select="selectDate" />
        </div>
      </div>

      <div class="content">
        <header class="head">
          <h1>我的笔记</h1>
          <div class="head-actions">
            <form class="search" role="search" @submit.prevent="submitSearch">
              <input
                v-model="searchInput"
                type="search"
                placeholder="搜索标题或正文"
                aria-label="搜索笔记"
                @input="onSearchInput"
                @search="onSearchInput"
              />
              <button v-if="hasSearch" type="button" class="btn" @click="clearSearch">清除</button>
            </form>
            <span v-if="selectedDate !== null" class="filter-chip">
              {{ selectedDate }} · {{ visibleNotes.length }} 篇
              <button type="button" aria-label="清除日期筛选" @click="selectDate(null)">×</button>
            </span>
            <RouterLink class="btn btn-primary" :to="{ name: 'note-new' }">新建笔记</RouterLink>
          </div>
        </header>

        <nav class="scopes">
          <button
            :class="['btn', { active: scope === 'active' }]"
            type="button"
            @click="changeScope('active')"
          >
            全部笔记
          </button>
          <button
            :class="['btn', { active: scope === 'archived' }]"
            type="button"
            @click="changeScope('archived')"
          >
            已归档
          </button>
        </nav>

        <p v-if="error !== ''" class="form-error">{{ error }}</p>

        <p v-if="!firstLoadDone && notes.loading" class="muted">加载中…</p>

        <p v-else-if="visibleNotes.length === 0" class="muted empty">
          {{
            hasSearch
              ? '没有找到相关笔记'
              : selectedDate !== null
                ? '那天没有笔记'
                : scope === 'archived'
                  ? '还没有归档的笔记'
                  : '还没有笔记，点击右上角新建一篇'
          }}
        </p>

        <ul v-else class="list">
          <NoteItem
            v-for="note in visibleNotes"
            :key="note.id"
            :note="note"
            :reindexing="reindexingIds.includes(note.id)"
            @open="open"
            @toggle-pin="(id) => run(() => notes.togglePin(id))"
            @toggle-archive="(id) => run(() => notes.toggleArchive(id))"
            @reindex="indexNote"
            @remove="remove"
          />
        </ul>

        <footer v-if="selectedDate === null && totalPages > 1" class="pager">
          <button class="btn" type="button" :disabled="currentPage <= 1" @click="goToPage(currentPage - 1)">
            上一页
          </button>
          <span class="muted">{{ currentPage }} / {{ totalPages }}（共 {{ notes.total }} 条）</span>
          <button
            class="btn"
            type="button"
            :disabled="currentPage >= totalPages"
            @click="goToPage(currentPage + 1)"
          >
            下一页
          </button>
        </footer>
      </div>
    </div>
  </section>
</template>

<style scoped>
/* 覆盖全局 .page 的 1120px 上限：本页要撑满可用宽度，让左栏贴左、笔记列居中 */
.page {
  max-width: none;
  width: 100%;
}

.layout {
  display: grid;
  grid-template-columns: 480px minmax(0, 1fr);
  align-items: start;
  gap: var(--space-8);
}

/* 左栏：待办纵向占满，右侧是「时间 + 日历」竖排 */
.rail {
  position: sticky;
  top: var(--space-8);
  /* 下沉到侧栏 hover 标签之下，避免遮挡「笔记/文件/知识库」提示 */
  z-index: 0;
  display: grid;
  grid-template-columns: minmax(0, 1fr) 250px;
  align-items: stretch;
  gap: var(--space-3);
}

.col {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  min-width: 0;
}

/* 笔记列在左栏右侧的剩余空间里居中 */
.content {
  width: 100%;
  max-width: 720px;
  min-width: 0;
  margin-inline: auto;
}

.head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 16px;
  margin-bottom: 16px;
}

h1 {
  margin: 0;
  font-size: 22px;
}

.head-actions {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  flex-wrap: wrap;
}

.search {
  display: flex;
  align-items: center;
  gap: 8px;
}

.search input {
  width: 220px;
  /* 与右侧「新建笔记」按钮、日期筛选标签同为 36px；line-height 与 appearance
     也要和按钮一致，否则输入框继承 body 的 1.6 会让文字垂直位置错位。 */
  height: 36px;
  padding: 0 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg);
  color: inherit;
  font-size: 14px;
  line-height: 1;
  appearance: none;
}

/* 搜索框与「清除」按钮用 flex 居中，避免按钮把表单撑高 */
.search .btn {
  height: 36px;
}

.filter-chip {
  display: inline-flex;
  align-items: center;
  gap: var(--space-2);
  height: 36px;
  padding: 0 var(--space-3);
  border: 1px solid var(--accent);
  border-radius: var(--radius);
  background: var(--accent-soft);
  color: var(--accent);
  font-size: 13px;
}

.filter-chip button {
  padding: 0 2px;
  border: none;
  background: none;
  color: inherit;
  font-size: 18px;
  line-height: 1;
}

.scopes {
  display: flex;
  gap: 8px;
  margin-bottom: 16px;
}

.scopes .active {
  border-color: var(--accent);
  color: var(--accent);
}

.list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.muted {
  color: var(--fg-muted);
}

.empty {
  padding: 40px 0;
  text-align: center;
}

.pager {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-wrap: wrap;
  gap: 16px;
  margin-top: 20px;
}
@media (max-width: 1000px) {
  .layout {
    grid-template-columns: minmax(0, 1fr);
    gap: var(--space-5);
  }

  .rail {
    position: static;
  }
}

/* 窗口足够宽（≥1860px）时，笔记列相对整个窗口居中，左栏叠在它左侧的留白里 */
@media (min-width: 1860px) {
  .layout {
    grid-template-columns: minmax(0, 1fr);
  }

  .rail {
    grid-area: 1 / 1;
    justify-self: start;
    align-self: start;
    width: 480px;
  }

  .content {
    grid-area: 1 / 1;
    justify-self: center;
  }
}

/* 中等宽度（1280–1859px）：左右留白放不下 480px 的双列左栏，若仍用双列，
   笔记列只能挤到右侧贴边（1440px 屏实测偏右 288px）。这里把左栏收窄为
   280px 单列（待办 → 时间 → 日历竖排），笔记列宽度取「留白两侧各留
   296px」后的余量，从而在常见笔记本屏幕上仍然居中。
   下限 1240 的由来：1280 宽屏幕扣掉滚动条约 1264，仍需居中；更窄时笔记列会缩到 536px 以下，可读性下降，退回流式布局。 */
@media (min-width: 1240px) and (max-width: 1859px) {
  .layout {
    grid-template-columns: minmax(0, 1fr);
  }

  .rail {
    grid-area: 1 / 1;
    justify-self: start;
    align-self: start;
    display: flex;
    flex-direction: column;
    width: 280px;
  }

  /* 时间卡与日历原本在 .col 里竖排，这里让它们直接成为左栏的 flex 子项 */
  .col {
    display: contents;
  }

  .content {
    grid-area: 1 / 1;
    justify-self: center;
    max-width: min(720px, 100% - 592px);
  }
}

@media (max-width: 640px) {
  .rail {
    grid-template-columns: minmax(0, 1fr);
  }

  .col {
    flex-direction: row;
    align-items: flex-start;
  }

  .col > * {
    flex: 1 1 0;
    min-width: 0;
  }
}

@media (max-width: 480px) {
  .head-actions > .btn { width: 100%; text-align: center; }
  .scopes { flex-wrap: wrap; }
}
</style>
