<!-- 管理后台--前端：用户、角色、权限、日志、持久化与附件存储管理入口。 -->
<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { adminApi, instanceSettingApi } from '../api/admin'
import { useAuthStore } from '../stores/auth'
import VoiceModelsPanel from '../components/admin/VoiceModelsPanel.vue'
import { CRON_OPTIONS, usePersistenceStore } from '../stores/persistence'
import { useAttachmentStorageStore } from '../stores/attachmentStorage'
import type { BackupRecord, PersistenceSetting } from '../types/persistence'
import type {
  AttachmentItem,
  AttachmentStorageSetting,
} from '../types/attachmentStorage'
import type {
  AdminUser,
  GeneralSetting,
  LogEntry,
  LogLevelFilter,
  LogTab,
  LoginLogFilters,
  LoginLogItem,
  ModelConfig,
  ModelTarget,
  OperationLogFilters,
  OperationLogItem,
} from '../types/admin'
import { logLevelClass } from '../utils/logs'

type Section = 'users' | 'policies' | 'rag' | 'persistence' | 'attachments' | 'logs'
type RoleChoice = 'ROLE_ADMIN' | 'ROLE_USER'

const SECTION_IDS: Section[] = ['users', 'policies', 'rag', 'persistence', 'attachments', 'logs']

const route = useRoute()
const auth = useAuthStore()
const persistence = usePersistenceStore()
const attachmentStorage = useAttachmentStorageStore()

// 分区由左侧全站侧边栏的链接驱动（/admin?section=xxx），页面内不再放第二层侧栏
const section = computed<Section>(() => {
  const value = route.query.section
  return typeof value === 'string' && SECTION_IDS.includes(value as Section)
    ? value as Section
    : 'users'
})

/** 当前登录用户：禁止对自己降权 / 禁用 / 删除，避免把实例锁在外面。 */
const currentUserId = computed(() => auth.user?.id ?? null)
function isSelf(user: AdminUser): boolean {
  return user.id === currentUserId.value
}

/** 初始管理员（首位注册账号）：任何管理员都不能更新或删除，只能本人维护自己。 */
function isInitialAdmin(user: AdminUser): boolean {
  return user.initialAdmin === true
}

const sectionTitles: Record<Section, { title: string; sub: string }> = {
  users: { title: '成员管理', sub: '管理实例成员，调整角色、重置密码与用户名' },
  policies: { title: '访问与策略', sub: '控制该实例的注册、登录、资料编辑和日历默认行为' },
  rag: { title: '模型配置', sub: '配置嵌入式模型与文本模型的大模型接入，并测试连通性' },
  persistence: { title: '数据持久化', sub: '管理数据快照的目录、周期、历史与恢复' },
  attachments: { title: '附件存储', sub: '选择新附件的保存位置：本地文件系统或应用数据库' },
  logs: { title: '日志中心', sub: '运行日志 / 登录日志 / 操作日志，支持筛选与分页' },
}

const error = ref('')
const notice = ref('')

async function run(action: () => Promise<void>): Promise<void> {
  error.value = ''
  notice.value = ''
  try {
    await action()
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '操作失败'
  }
}

function loadSection(next: Section): void {
  error.value = ''
  notice.value = ''
  if (next !== 'persistence') persistence.cancelPolling()
  if (next === 'users') void loadUsers()
  else if (next === 'policies') void loadGeneral()
  else if (next === 'rag') void loadModel()
  else if (next === 'persistence') void loadPersistencePanel()
  else if (next === 'attachments') void loadAttachmentStoragePanel()
  else if (next === 'logs') void loadLogs(true)
}

/**
 * 分区切换时重新拉取数据；同一组件复用不会重新挂载。
 * 注意：首次加载放到 onMounted 而非 watch 的 immediate 回调——immediate 会在 setup
 * 阶段同步触发 loadSection，此时下方用 const 声明的 users/general/rag 等 ref 尚在
 * 暂时性死区，访问会抛 "Cannot access 'x' before initialization"。
 */
watch(section, loadSection)

// 权限管理--前端：管理成员、角色和管理员权限。
// ---- 成员管理 ----
const users = ref<AdminUser[]>([])
const editingUser = ref<AdminUser | null>(null)
const savingEdit = ref(false)
const editForm = ref<{ role: RoleChoice; username: string; password: string }>({
  role: 'ROLE_USER', username: '', password: '',
})
const creating = ref(false)
const savingCreate = ref(false)
const createForm = ref({ username: '', password: '' })

async function loadUsers(): Promise<void> {
  await run(async () => { users.value = await adminApi.users() })
}

function openCreate(): void {
  error.value = ''
  notice.value = ''
  createForm.value = { username: '', password: '' }
  creating.value = true
}

function closeCreate(): void {
  creating.value = false
  error.value = ''
}

async function saveCreate(): Promise<void> {
  if (savingCreate.value) return
  const username = createForm.value.username.trim()
  const password = createForm.value.password
  if (username.length < 3 || username.length > 32) { error.value = '用户名长度需在 3-32 之间'; return }
  if (password.length < 6 || password.length > 64) { error.value = '密码长度需在 6-64 之间'; return }
  savingCreate.value = true
  error.value = ''
  try {
    await adminApi.createUser({ username, password })
    creating.value = false
    await loadUsers()
    notice.value = `成员「${username}」已创建`
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '创建失败'
  } finally {
    savingCreate.value = false
  }
}

function isAdmin(user: AdminUser): boolean {
  return user.roles.includes('ROLE_ADMIN')
}

function userStatus(status: number): string {
  return status === 1 ? '启用' : '禁用'
}

function openEdit(user: AdminUser): void {
  if (isInitialAdmin(user)) {
    error.value = '初始管理员不可被其他管理员修改，只能由本人维护自己的资料与密码'
    return
  }
  if (isSelf(user)) {
    error.value = '不能通过成员管理修改自己的账号，请前往个人资料页'
    return
  }
  error.value = ''
  editingUser.value = user
  editForm.value = {
    role: isAdmin(user) ? 'ROLE_ADMIN' : 'ROLE_USER',
    username: user.username,
    password: '',
  }
}

function closeEdit(): void {
  editingUser.value = null
  error.value = ''
}

async function saveEdit(): Promise<void> {
  const target = editingUser.value
  if (target === null || savingEdit.value) return
  if (isInitialAdmin(target)) {
    error.value = '初始管理员不可被其他管理员修改，只能由本人维护自己的资料与密码'
    return
  }
  if (isSelf(target)) {
    error.value = '不能通过成员管理修改自己的账号，请前往个人资料页'
    return
  }
  const nextUsername = editForm.value.username.trim()
  const nextPassword = editForm.value.password
  if (nextUsername === '') { error.value = '用户名不能为空'; return }
  if (nextPassword !== '' && (nextPassword.length < 6 || nextPassword.length > 64)) {
    error.value = '密码长度需在 6-64 之间'; return
  }
  savingEdit.value = true
  error.value = ''
  try {
    if (nextUsername !== target.username) {
      await adminApi.changeUsername(target.id, nextUsername)
    }
    if (nextPassword !== '') {
      await adminApi.changePassword(target.id, nextPassword)
    }
    const wasAdmin = isAdmin(target)
    if (editForm.value.role === 'ROLE_ADMIN' && !wasAdmin) await adminApi.grantAdmin(target.id)
    else if (editForm.value.role === 'ROLE_USER' && wasAdmin) await adminApi.revokeAdmin(target.id)
    editingUser.value = null
    await loadUsers()
    notice.value = '成员信息已更新'
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '更新失败'
  } finally {
    savingEdit.value = false
  }
}

async function removeUser(user: AdminUser): Promise<void> {
  if (isInitialAdmin(user)) {
    error.value = '初始管理员不可删除，该账号是实例的原始管理员'
    return
  }
  if (isSelf(user)) {
    error.value = '不能删除自己的账号，请由其他管理员操作'
    return
  }
  if (!window.confirm(`确定删除成员「${user.nickname || user.username}」吗？此操作不可撤销。`)) return
  await run(async () => {
    await adminApi.deleteUser(user.id)
    await loadUsers()
    notice.value = '成员已删除'
  })
}

// ---- 访问与策略开关 ----
const general = ref<GeneralSetting>({
  disallowUserRegistration: false,
  disallowPasswordAuth: false,
  forbidChangeUsername: false,
  forbidChangeNickname: false,
})
// 只暴露注册与用户名两项；其余字段仍随 general 整体提交，避免保存时把已有设置清掉
const policyFields: { key: keyof GeneralSetting; name: string; hint: string }[] = [
  { key: 'disallowUserRegistration', name: '禁用用户注册', hint: '阻止新用户从注册页面创建账号。' },
  { key: 'forbidChangeUsername', name: '禁止修改用户名', hint: '阻止用户修改登录用户名。管理员代改不受此限制。' },
]

async function loadGeneral(): Promise<void> {
  await run(async () => { general.value = await instanceSettingApi.general() })
}

async function saveGeneral(): Promise<void> {
  await run(async () => {
    general.value = await instanceSettingApi.updateGeneral(general.value)
    notice.value = '访问与策略已保存'
  })
}

// ---- 大模型配置（嵌入式模型 / 文本模型） ----
const modelConfig = ref<ModelConfig>({
  embedding: { enabled: false, baseUrl: '', apiKey: '', model: '' },
  text: { enabled: false, baseUrl: '', apiKey: '', model: '' },
})
const testBusy = ref<'EMBEDDING' | 'TEXT' | null>(null)

function defaultTarget(): ModelTarget {
  return { enabled: false, baseUrl: '', apiKey: '', model: '' }
}

/** 保存状态灯：unsaved 未保存(黄) / success 保存成功(绿) / failed 保存失败(红)。 */
const saveState = ref<'unsaved' | 'success' | 'failed'>('success')
const saveBusy = ref(false)

/** 程序化赋值（加载/保存回填）不应把状态灯打回「未保存」，用标志位跳过脏检测。 */
let suppressDirtyWatch = false
watch(modelConfig, () => {
  if (!suppressDirtyWatch) saveState.value = 'unsaved'
}, { deep: true, flush: 'sync' })

async function loadModel(): Promise<void> {
  await run(async () => {
    const config = await instanceSettingApi.model()
    suppressDirtyWatch = true
    modelConfig.value = {
      embedding: { ...defaultTarget(), ...config.embedding },
      text: { ...defaultTarget(), ...config.text },
    }
    saveState.value = 'success'
    suppressDirtyWatch = false
  })
}

async function saveModel(): Promise<void> {
  if (saveBusy.value) return
  saveBusy.value = true
  try {
    const saved = await instanceSettingApi.updateModel(modelConfig.value)
    suppressDirtyWatch = true
    modelConfig.value = saved
    saveState.value = 'success'
    suppressDirtyWatch = false
    resultDialog.value = { success: true, title: '保存成功', message: '模型配置已保存' }
  } catch (caught) {
    saveState.value = 'failed'
    resultDialog.value = {
      success: false,
      title: '保存失败',
      message: caught instanceof Error ? caught.message : '保存配置失败，请稍后重试',
    }
  } finally {
    saveBusy.value = false
  }
}

/** 通用结果弹窗（测试连通性 / 保存配置共用，成功失败都在这里展示，不占用页面顶部提示）。 */
const resultDialog = ref<{ success: boolean; title: string; message: string } | null>(null)

async function testModel(kind: 'EMBEDDING' | 'TEXT'): Promise<void> {
  if (testBusy.value !== null) return
  testBusy.value = kind
  const label = kind === 'EMBEDDING' ? '嵌入式模型' : '文本模型'
  try {
    const result = await instanceSettingApi.testModel(kind)
    resultDialog.value = {
      success: result.success,
      title: `${label}连接${result.success ? '成功' : '失败'}`,
      message: result.message,
    }
  } catch (caught) {
    resultDialog.value = {
      success: false,
      title: `${label}连接失败`,
      message: caught instanceof Error ? caught.message : '连通性测试失败，请检查网络或配置',
    }
  } finally {
    testBusy.value = null
  }
}

// 数据持久化--前端：管理备份策略、快照和恢复。
// ---- 数据快照 ----
const settingDraft = ref<PersistenceSetting>({
  enabled: true, storagePath: '', autoBackup: false, backupCron: '0 0 3 * * *', retentionDays: 30,
})
const restoreTarget = ref<BackupRecord | null>(null)
const restoreConfirm = ref('')
const restoreOpen = ref(false)

async function loadPersistencePanel(): Promise<void> {
  persistence.cancelPolling()
  await run(async () => {
    await persistence.loadAll()
    if (persistence.setting !== null) settingDraft.value = { ...persistence.setting }
  })
}

async function savePersistenceSetting(): Promise<void> {
  await run(async () => {
    await persistence.saveSetting({ ...settingDraft.value })
    if (persistence.setting !== null) settingDraft.value = { ...persistence.setting }
    notice.value = '快照策略已保存'
  })
}

const customCron = computed(() =>
  !CRON_OPTIONS.some((option) => option.value === settingDraft.value.backupCron))

async function doBackup(): Promise<void> {
  await run(async () => {
    await persistence.startBackup()
    notice.value = '备份完成，已加入历史列表'
  })
}

async function doVerify(id: number): Promise<void> {
  await run(async () => {
    const result = await persistence.verify(id)
    notice.value = result.valid ? '归档校验通过' : `归档校验失败：${result.reason ?? ''}`
  })
}

async function doRemove(record: BackupRecord): Promise<void> {
  if (!window.confirm(`删除归档「${record.fileName}」？该操作不可撤销。`)) return
  await run(async () => {
    await persistence.remove(record.id)
    notice.value = '归档已删除'
  })
}

async function doDownload(record: BackupRecord): Promise<void> {
  await run(async () => { await persistence.download(record.id, record.fileName) })
}

function openRestore(record: BackupRecord): void {
  restoreTarget.value = record
  restoreConfirm.value = ''
  restoreOpen.value = true
}

async function doRestore(): Promise<void> {
  if (restoreConfirm.value !== 'RESTORE' || restoreTarget.value === null) return
  const id = restoreTarget.value.id
  await run(async () => {
    await persistence.startRestore(id)
    restoreOpen.value = false
    restoreTarget.value = null
    notice.value = '数据恢复完成，索引重建已安排；失败请查看日志和索引状态'
  })
}

function formatBytes(bytes: number): string {
  if (!bytes) return '—'
  return bytes < 1024 * 1024
    ? `${(bytes / 1024).toFixed(1)} KB`
    : `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

function formatTime(value: string | null): string {
  if (!value) return '—'
  const date = new Date(value.includes('T') ? value : value.replace(' ', 'T'))
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-CN')
}

// ---- 附件存储 ----
const storageDraft = ref<AttachmentStorageSetting>({
  mode: 'LOCAL_FS', localDir: './data/attachments', maxSizeMb: 20,
})
/** 保存前待确认的模式切换：null 表示当前保存不改变模式，无需弹窗。 */
const pendingMode = ref<'LOCAL_FS' | 'DATABASE' | null>(null)
const switchOpen = ref(false)
const uploadBusy = ref(false)

async function loadAttachmentStoragePanel(): Promise<void> {
  await run(async () => {
    await attachmentStorage.loadAll()
    if (attachmentStorage.setting !== null) storageDraft.value = { ...attachmentStorage.setting }
  })
}

/** 点保存：模式没变直接保存；变了先弹二次确认。 */
function saveAttachmentSetting(): void {
  const original = attachmentStorage.setting?.mode ?? 'LOCAL_FS'
  if (storageDraft.value.mode !== original) {
    pendingMode.value = storageDraft.value.mode
    switchOpen.value = true
    return
  }
  void commitAttachmentSetting()
}

async function commitAttachmentSetting(): Promise<void> {
  switchOpen.value = false
  pendingMode.value = null
  await run(async () => {
    const saved = await attachmentStorage.saveSetting({ ...storageDraft.value })
    storageDraft.value = { ...saved }
    notice.value = '附件存储方式已更新，仅对新附件生效'
  })
}

async function doUploadAttachment(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  uploadBusy.value = true
  await run(async () => {
    await attachmentStorage.upload(file)
    await attachmentStorage.loadAll()
    notice.value = '附件已上传'
  })
  uploadBusy.value = false
  input.value = ''
}

async function doRemoveAttachment(item: AttachmentItem): Promise<void> {
  if (!window.confirm(`删除附件「${item.originalName}」？该操作不可撤销。`)) return
  await run(async () => {
    await attachmentStorage.remove(item.id)
    notice.value = '附件已删除'
  })
}

async function doDownloadAttachment(item: AttachmentItem): Promise<void> {
  await run(async () => { await attachmentStorage.download(item.id, item.originalName) })
}

// 日志--前端：查询、筛选和展示运行日志、登录日志及操作日志。
// ---- 运行日志 ----
// 运行日志级别筛选（默认 ALL 表示不过滤）
const logLevel = ref<LogLevelFilter>('ALL')
// 运行日志关键字
const logKeyword = ref('')
// 运行日志 traceId
const logTraceId = ref('')
// 运行日志条目列表
const logItems = ref<LogEntry[]>([])
// 运行日志下一页页码
const logNextPage = ref(1)
// 运行日志总条数
const logTotal = ref(0)
// 是否还有更多运行日志
const logHasMore = ref(false)
// 运行日志加载态
const logLoading = ref(false)
// 当前展开详情的运行日志下标（null 表示无）
const expandedLog = ref<number | null>(null)

// 加载运行日志：reset 为 true 重新加载第一页，否则追加下一页
async function loadLogs(reset: boolean): Promise<void> {
  // 已在加载则直接返回，避免并发重复请求
  if (logLoading.value) return
  logLoading.value = true
  error.value = ''
  try {
    // 重置时从第 1 页开始，否则用下一页页码
    const page = reset ? 1 : logNextPage.value
    // 调用运行日志接口（每页 50 条）
    const data = await adminApi.logs({
      page,
      size: 50,
      level: logLevel.value,
      keyword: logKeyword.value,
      traceId: logTraceId.value,
    })
    // 重置则覆盖，否则在原列表后追加
    logItems.value = reset ? data.items : [...logItems.value, ...data.items]
    logNextPage.value = page + 1
    logTotal.value = data.total
    logHasMore.value = data.hasMore
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '加载日志失败'
  } finally {
    logLoading.value = false
  }
}

// 刷新运行日志（回到第一页重新加载）
function refreshLogs(): void {
  void loadLogs(true)
}

// 加载更多运行日志
function loadMoreLogs(): void {
  void loadLogs(false)
}

// 应用运行日志筛选（回到第一页）
function applyLogFilters(): void {
  void loadLogs(true)
}

// 展开 / 收起某条运行日志（再点同一行则收起）
function toggleLog(index: number): void {
  expandedLog.value = expandedLog.value === index ? null : index
}

// ---- 日志中心：运行 / 登录 / 操作 三个标签页 ----
// 三个标签页配置
const LOG_TABS: { id: LogTab; label: string }[] = [
  { id: 'runtime', label: '运行日志' },
  { id: 'login', label: '登录日志' },
  { id: 'operation', label: '操作日志' },
]
// 当前激活的日志标签页
const logTab = ref<LogTab>('runtime')

// 切换标签页：首次进入时懒加载对应数据
function switchLogTab(tab: LogTab): void {
  logTab.value = tab
  // 首次进入登录日志页且尚未加载过则加载
  if (tab === 'login' && loginLogItems.value.length === 0) void loadLoginLogs(1)
  // 首次进入操作日志页且尚未加载过则加载
  if (tab === 'operation' && operationLogItems.value.length === 0) void loadOperationLogs(1)
}

// 刷新当前激活标签页的数据
function refreshActiveLogs(): void {
  if (logTab.value === 'runtime') {
    // 运行日志刷新
    refreshLogs()
  } else if (logTab.value === 'login') {
    // 登录日志刷新到当前页
    void loadLoginLogs(loginLogPage.value)
  } else {
    // 操作日志刷新到当前页
    void loadOperationLogs(operationLogPage.value)
  }
}

// ---- 登录日志 ----
// 登录日志每页条数
const LOGIN_PAGE_SIZE = 20
// 登录日志筛选条件
const loginFilters = reactive<LoginLogFilters>({ username: '', loginType: '', success: '', keyword: '' })
// 登录日志条目列表
const loginLogItems = ref<LoginLogItem[]>([])
// 登录日志总条数
const loginLogTotal = ref(0)
// 登录日志当前页
const loginLogPage = ref(1)
// 登录日志加载态
const loginLogLoading = ref(false)
// 登录日志总页数（至少 1 页）
const loginLogTotalPages = computed(() => Math.max(1, Math.ceil(loginLogTotal.value / LOGIN_PAGE_SIZE)))

// 加载指定页的登录日志
async function loadLoginLogs(page: number): Promise<void> {
  // 已在加载则返回
  if (loginLogLoading.value) return
  loginLogLoading.value = true
  error.value = ''
  try {
    // 调用登录日志接口
    const data = await adminApi.loginLogs({
      page,
      size: LOGIN_PAGE_SIZE,
      username: loginFilters.username,
      loginType: loginFilters.loginType,
      success: loginFilters.success,
      keyword: loginFilters.keyword,
    })
    // 更新条目、总数与当前页
    loginLogItems.value = data.records
    loginLogTotal.value = data.total
    loginLogPage.value = data.page
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '加载登录日志失败'
  } finally {
    loginLogLoading.value = false
  }
}

// 应用登录日志筛选（回到第 1 页）
function applyLoginFilters(): void {
  void loadLoginLogs(1)
}

// ---- 操作日志 ----
// 操作日志每页条数
const OPERATION_PAGE_SIZE = 20
// 操作日志筛选条件
const operationFilters = reactive<OperationLogFilters>({ module: '', username: '', success: '', keyword: '' })
// 操作日志条目列表
const operationLogItems = ref<OperationLogItem[]>([])
// 操作日志总条数
const operationLogTotal = ref(0)
// 操作日志当前页
const operationLogPage = ref(1)
// 操作日志加载态
const operationLogLoading = ref(false)
// 当前展开详情的操作日志下标
const expandedOperation = ref<number | null>(null)
// 操作日志总页数（至少 1 页）
const operationLogTotalPages = computed(() =>
  Math.max(1, Math.ceil(operationLogTotal.value / OPERATION_PAGE_SIZE)))

// 加载指定页的操作日志
async function loadOperationLogs(page: number): Promise<void> {
  // 已在加载则返回
  if (operationLogLoading.value) return
  operationLogLoading.value = true
  error.value = ''
  try {
    // 调用操作日志接口
    const data = await adminApi.operationLogs({
      page,
      size: OPERATION_PAGE_SIZE,
      module: operationFilters.module,
      username: operationFilters.username,
      success: operationFilters.success,
      keyword: operationFilters.keyword,
    })
    // 更新条目、总数、当前页，并收起展开的详情
    operationLogItems.value = data.records
    operationLogTotal.value = data.total
    operationLogPage.value = data.page
    expandedOperation.value = null
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '加载操作日志失败'
  } finally {
    operationLogLoading.value = false
  }
}

// 应用操作日志筛选（回到第 1 页）
function applyOperationFilters(): void {
  void loadOperationLogs(1)
}

// 展开 / 收起某条操作日志详情
function toggleOperation(index: number): void {
  expandedOperation.value = expandedOperation.value === index ? null : index
}

/** 登录方式的中文展示。 */
function loginTypeLabel(type: string | null): string {
  // 密码登录
  if (type === 'PASSWORD') return '密码登录'
  // SSO 登录
  if (type === 'SSO') return 'SSO 登录'
  // 未知类型原样返回，空则显示占位
  return type ?? '—'
}

onMounted(() => loadSection(section.value))
onUnmounted(() => persistence.cancelPolling())

</script>

<template>
  <div class="admin-shell">
    <div class="content">
      <header class="page-head">
        <div class="page-head__text">
          <h1 class="page-title">{{ sectionTitles[section].title }}</h1>
          <p class="page-sub">{{ sectionTitles[section].sub }}</p>
        </div>
      </header>

      <p v-if="error !== ''" class="form-error">{{ error }}</p>
      <p v-if="notice !== ''" class="form-notice">{{ notice }}</p>

      <!-- 成员管理 -->
      <section v-if="section === 'users'" class="card">
        <div class="card__head">
          <h2 class="card__title">成员列表</h2>
          <span class="card__hint">{{ users.length }} 位成员</span>
          <div class="spacer" />
          <button class="btn btn-primary btn-sm" type="button" @click="openCreate">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" aria-hidden="true"><path d="M12 5v14M5 12h14" /></svg>
            新增成员
          </button>
        </div>
        <div v-if="users.length === 0" class="panel-empty">暂无成员数据（需 ROLE_ADMIN 权限）。</div>
        <table v-else class="table">
          <thead>
            <tr><th>成员</th><th>ID</th><th>角色</th><th>状态</th><th class="col-action">操作</th></tr>
          </thead>
          <tbody>
            <tr v-for="user in users" :key="user.id">
              <td>
                <div class="user-cell">
                  <span class="avatar avatar--sm">{{ (user.nickname || user.username).slice(0, 1).toUpperCase() }}</span>
                  <div class="user-cell__text">
                    <span class="cell-strong">
                      {{ user.nickname || user.username }}
                      <span v-if="isInitialAdmin(user)" class="chip chip--outline chip--inline">初始管理员</span>
                    </span>
                    <span class="cell-muted">@{{ user.username }}</span>
                  </div>
                </div>
              </td>
              <td><span class="mono cell-muted">#{{ user.id }}</span></td>
              <td>
                <span class="chip" :class="isAdmin(user) ? 'chip--accent' : ''">
                  {{ isAdmin(user) ? '管理员' : '成员' }}
                </span>
              </td>
              <td>
                <span class="chip" :class="user.status === 1 ? 'chip--success' : 'chip--danger'">
                  {{ userStatus(user.status) }}
                </span>
              </td>
              <td class="col-action">
                <span v-if="isSelf(user)" class="chip chip--outline" title="请前往个人资料页修改自己的信息">当前账号</span>
                <span v-else-if="isInitialAdmin(user)" class="chip chip--outline" title="初始管理员不可被其他管理员更新或删除">受保护</span>
                <template v-else>
                  <button class="btn btn-ghost btn-sm" type="button" @click="openEdit(user)">更新</button>
                  <button class="btn btn-ghost btn-sm danger" type="button" @click="removeUser(user)">删除</button>
                </template>
              </td>
            </tr>
          </tbody>
        </table>
      </section>

      <!-- 访问与策略 -->
      <section v-else-if="section === 'policies'" class="card">
        <div class="card__head">
          <h2 class="card__title">访问与策略</h2>
          <span class="card__hint">控制该实例的注册、登录、资料编辑和日历默认行为</span>
        </div>
        <div class="policies">
          <div v-for="field in policyFields" :key="field.key" class="policy">
            <div class="policy__text">
              <span class="policy__name">{{ field.name }}</span>
              <span class="policy__hint">{{ field.hint }}</span>
            </div>
            <button
              type="button"
              class="switch"
              :class="{ 'is-on': general[field.key] }"
              role="switch"
              :aria-checked="general[field.key]"
              :aria-label="field.name"
              @click="general[field.key] = !general[field.key]"
            >
              <span class="switch__dot" />
            </button>
          </div>
        </div>
        <div class="card__foot">
          <span class="card__hint">保存后立即对所有成员生效</span>
          <div class="spacer" />
          <button class="btn btn-primary btn-sm" type="button" @click="saveGeneral">保存设置</button>
        </div>
      </section>

      <!-- 模型配置：嵌入式模型 / 文本模型 -->
      <section v-else-if="section === 'rag'" class="snapshot-page">
        <div class="card">
          <div class="card__head">
            <div>
              <h2 class="card__title">嵌入式模型</h2>
              <span class="card__hint">用于把文本切片转成向量，支撑笔记索引与检索</span>
            </div>
          </div>
          <div class="card__body form-stack">
            <div class="policy">
              <div class="policy__text">
                <span class="policy__name">启用嵌入式模型</span>
                <span class="policy__hint">关闭后笔记索引将跳过向量嵌入。</span>
              </div>
              <button type="button" class="switch" :class="{ 'is-on': modelConfig.embedding.enabled }" role="switch" :aria-checked="modelConfig.embedding.enabled" aria-label="启用嵌入式模型" @click="modelConfig.embedding.enabled = !modelConfig.embedding.enabled">
                <span class="switch__dot" />
              </button>
            </div>
            <label class="field">
              <span>API Base URL</span>
              <input v-model="modelConfig.embedding.baseUrl" class="control" type="text" placeholder="例如 https://api.siliconflow.cn/v1" />
            </label>
            <label class="field">
              <span>API Key</span>
              <input v-model="modelConfig.embedding.apiKey" class="control" type="password" placeholder="sk-…" autocomplete="off" />
            </label>
            <label class="field">
              <span>模型名称</span>
              <input v-model="modelConfig.embedding.model" class="control" type="text" placeholder="例如 BAAI/bge-large-zh-v1.5" />
            </label>
            <div class="card__foot">
              <button class="btn btn-ghost btn-sm" type="button" :disabled="testBusy !== null" @click="testModel('EMBEDDING')">
                {{ testBusy === 'EMBEDDING' ? '测试中…' : '测试连通性' }}
              </button>
              <div class="spacer" />
              <span class="save-state" :class="'is-' + saveState" :title="saveState === 'success' ? '已保存' : saveState === 'failed' ? '保存失败' : '有未保存的修改'" role="status" :aria-label="'保存状态：' + (saveState === 'success' ? '保存成功' : saveState === 'failed' ? '保存失败' : '未保存')">
                <span class="save-state__dot" />
              </span>
              <button class="btn btn-primary btn-sm" type="button" :disabled="saveBusy" @click="saveModel">{{ saveBusy ? '保存中…' : '保存配置' }}</button>
            </div>
          </div>
        </div>

        <div class="card">
          <div class="card__head">
            <div>
              <h2 class="card__title">文本模型</h2>
              <span class="card__hint">问答页可选模型由该服务的 /models 接口实时返回，此处 Base URL 与 API Key 决定清单来源</span>
            </div>
          </div>
          <div class="card__body form-stack">
            <div class="policy">
              <div class="policy__text">
                <span class="policy__name">启用文本模型</span>
                <span class="policy__hint">关闭后问答等文本任务将不可用。</span>
              </div>
              <button type="button" class="switch" :class="{ 'is-on': modelConfig.text.enabled }" role="switch" :aria-checked="modelConfig.text.enabled" aria-label="启用文本模型" @click="modelConfig.text.enabled = !modelConfig.text.enabled">
                <span class="switch__dot" />
              </button>
            </div>
            <label class="field">
              <span>API Base URL</span>
              <input v-model="modelConfig.text.baseUrl" class="control" type="text" placeholder="例如 https://api.deepseek.com" />
            </label>
            <label class="field">
              <span>API Key</span>
              <input v-model="modelConfig.text.apiKey" class="control" type="password" placeholder="sk-…" autocomplete="off" />
            </label>
            <label class="field">
              <span>默认模型名称（仅作回退）</span>
              <input v-model="modelConfig.text.model" class="control" type="text" placeholder="例如 deepseek-chat" />
            </label>
            <div class="card__foot">
              <button class="btn btn-ghost btn-sm" type="button" :disabled="testBusy !== null" @click="testModel('TEXT')">
                {{ testBusy === 'TEXT' ? '测试中…' : '测试连通性' }}
              </button>
              <div class="spacer" />
              <span class="save-state" :class="'is-' + saveState" :title="saveState === 'success' ? '已保存' : saveState === 'failed' ? '保存失败' : '有未保存的修改'" role="status" :aria-label="'保存状态：' + (saveState === 'success' ? '保存成功' : saveState === 'failed' ? '保存失败' : '未保存')">
                <span class="save-state__dot" />
              </span>
              <button class="btn btn-primary btn-sm" type="button" :disabled="saveBusy" @click="saveModel">{{ saveBusy ? '保存中…' : '保存配置' }}</button>
            </div>
          </div>
        </div>

        <VoiceModelsPanel />
      </section>

      <!-- 数据持久化：概览 / 策略 / 备份历史 -->
      <section v-else-if="section === 'persistence'" class="snapshot-page">
        <div class="card">
          <div class="card__head">
            <div>
              <h2 class="card__title">数据快照概览</h2>
              <span class="card__hint">业务数据由数据库持久化；这里管理整库快照、备份计划与恢复</span>
            </div>
            <button class="btn btn-primary btn-sm" type="button"
              :disabled="persistence.busy || persistence.status?.runningBackupId != null || persistence.status?.directoryWritable === false"
              @click="doBackup">
              {{ persistence.busy ? '执行中…' : '立即备份' }}
            </button>
          </div>
          <div class="card__body">
            <p v-if="persistence.status !== null && !persistence.status.directoryWritable" class="form-error">
              备份目录无法写入：{{ persistence.status.storagePath }}。请确认该路径是目录，且运行服务的账号对其有写权限。
            </p>
            <div v-if="persistence.status !== null" class="snapshot-grid">
              <div class="snapshot-stat"><span>数据库占用</span><strong>{{ formatBytes(persistence.status.databaseSizeBytes) }}</strong></div>
              <div class="snapshot-stat"><span>业务表 / 行数</span><strong>{{ persistence.status.tables.length }} / {{ persistence.status.totalRows }}</strong></div>
              <div class="snapshot-stat"><span>索引切片</span><strong>{{ persistence.status.indexChunks }}</strong></div>
              <div class="snapshot-stat"><span>上次备份</span><strong>{{ persistence.status.lastBackup === null ? '尚无' : formatTime(persistence.status.lastBackup.finishedAt) }}</strong></div>
              <div class="snapshot-stat"><span>下次自动备份</span><strong>{{ persistence.status.nextRunAt === null ? '未安排' : formatTime(persistence.status.nextRunAt) }}</strong></div>
            </div>
            <p v-if="persistence.status !== null" class="snapshot-line">
              备份目录 <code>{{ persistence.status.storagePath }}</code>
              <span class="chip chip--outline">{{ persistence.status.directoryWritable ? '可写' : '不可写' }}</span>
              <span v-if="!persistence.status.autoBackupEnabled" class="chip chip--outline">运维已暂停自动备份</span>
            </p>
            <p v-if="persistence.task !== null" class="task-line">
              任务 {{ persistence.task.kind }}：{{ persistence.task.message }}
              <span v-if="persistence.task.totalTables > 1">（{{ persistence.task.completedTables }}/{{ persistence.task.totalTables }} 张表）</span>
            </p>
          </div>
        </div>

        <div class="card">
          <div class="card__head">
            <h2 class="card__title">备份策略</h2>
            <span class="card__hint">仅对当前实例生效，保存后由服务端校验并规范化</span>
          </div>
          <form class="card__body form-stack" @submit.prevent="savePersistenceSetting">
            <div class="policy">
              <div class="policy__text">
                <span class="policy__name">启用快照备份</span>
                <span class="policy__hint">关闭后停止自动快照；业务数据仍由数据库持久化，不受影响。</span>
              </div>
              <button type="button" class="switch" :class="{ 'is-on': settingDraft.enabled }" role="switch"
                :aria-checked="settingDraft.enabled" aria-label="启用快照备份"
                @click="settingDraft.enabled = !settingDraft.enabled"><span class="switch__dot" /></button>
            </div>
            <label class="field">
              <span>备份目录</span>
              <input v-model="settingDraft.storagePath" class="control" type="text" placeholder="./data/backups 或 /var/lib/aireview/backups" />
            </label>
            <div class="policy">
              <div class="policy__text">
                <span class="policy__name">自动备份</span>
                <span class="policy__hint">按下方周期生成整库快照，超出保留天数的归档会被清理。</span>
              </div>
              <button type="button" class="switch" :class="{ 'is-on': settingDraft.autoBackup }" role="switch"
                :aria-checked="settingDraft.autoBackup" aria-label="自动备份"
                @click="settingDraft.autoBackup = !settingDraft.autoBackup"><span class="switch__dot" /></button>
            </div>
            <label class="field">
              <span>备份周期</span>
              <select v-model="settingDraft.backupCron" class="control">
                <option v-for="option in CRON_OPTIONS" :key="option.value" :value="option.value">{{ option.label }}</option>
                <option v-if="customCron" :value="settingDraft.backupCron">自定义：{{ settingDraft.backupCron }}</option>
              </select>
            </label>
            <label class="field">
              <span>保留天数</span>
              <input v-model.number="settingDraft.retentionDays" class="control" type="number" min="1" max="3650" />
            </label>
            <p class="modal__hint">归档内含密码哈希与访问令牌摘要，请只放在受控目录，勿外传。</p>
            <div class="card__foot">
              <div class="spacer" />
              <button class="btn btn-primary btn-sm" type="submit">保存策略</button>
            </div>
          </form>
        </div>

        <div class="card">
          <div class="card__head">
            <h2 class="card__title">备份历史</h2>
            <span class="card__hint">共 {{ persistence.total }} 份归档</span>
          </div>
          <div class="card__body">
            <p v-if="persistence.records.length === 0" class="panel-empty">还没有备份，点右上角「立即备份」生成第一份快照。</p>
            <table v-else class="table">
              <thead>
                <tr><th>生成时间</th><th>来源</th><th>状态</th><th>大小</th><th>行数</th><th class="col-action">操作</th></tr>
              </thead>
              <tbody>
                <tr v-for="record in persistence.records" :key="record.id">
                  <td>{{ formatTime(record.startedAt) }}</td>
                  <td>
                    <span class="chip chip--outline">{{ record.triggerType === 'AUTO' ? '自动' : record.triggerType === 'PRE_RESTORE' ? '恢复前' : '手动' }}</span>
                    <span v-if="record.keepForever" class="chip chip--accent">长期保留</span>
                  </td>
                  <td>
                    <span :class="['chip', record.status === 'SUCCESS' ? 'chip--accent' : record.status === 'FAILED' ? 'chip--danger' : 'chip--outline']">{{ record.status }}</span>
                    <span v-if="record.errorMessage" class="cell-muted" :title="record.errorMessage"> · {{ record.errorMessage }}</span>
                  </td>
                  <td>{{ formatBytes(record.sizeBytes) }}</td>
                  <td>{{ record.rowCount || '—' }}</td>
                  <td class="col-action">
                    <template v-if="record.status === 'SUCCESS'">
                      <button class="btn btn-ghost btn-sm" type="button" @click="doDownload(record)">下载</button>
                      <button class="btn btn-ghost btn-sm" type="button" @click="doVerify(record.id)">校验</button>
                      <button class="btn btn-ghost btn-sm" type="button" @click="openRestore(record)">恢复</button>
                    </template>
                    <button class="btn btn-ghost btn-sm" type="button" @click="doRemove(record)">删除</button>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>

        <div v-if="restoreOpen && restoreTarget !== null" class="modal-mask" @click.self="restoreOpen = false">
          <div class="modal card" role="dialog" aria-modal="true" aria-labelledby="restore-title">
            <div class="card__head">
              <h2 id="restore-title" class="card__title">恢复数据快照</h2>
              <button class="btn btn-ghost btn-sm" type="button" @click="restoreOpen = false">关闭</button>
            </div>
            <div class="card__body form-stack">
              <p class="modal__hint">
                将用 <code>{{ restoreTarget.fileName }}</code> 覆盖快照包含的业务表。
                系统会先自动生成一份「恢复前」快照作为回退点；恢复期间请勿操作实例。
              </p>
              <p class="form-error" role="alert">
                恢复会覆盖用户表，但保留未纳入快照的聊天、用量和推荐行为数据。
                跨环境恢复或用户 ID 被复用时，这些数据可能归属错误或被其他用户访问。
                恢复前快照也不包含这些数据，请先核对账户与用户 ID 的对应关系并单独备份。
              </p>
              <label class="field">
                <span>输入 RESTORE 确认</span>
                <input v-model="restoreConfirm" class="control mono" type="text" placeholder="RESTORE" />
              </label>
            </div>
            <div class="card__foot">
              <div class="spacer" />
              <button class="btn btn-ghost btn-sm" type="button" @click="restoreOpen = false">取消</button>
              <button class="btn btn-danger btn-sm" type="button" :disabled="restoreConfirm !== 'RESTORE' || persistence.busy" @click="doRestore">
                确认恢复
              </button>
            </div>
          </div>
        </div>
      </section>

      <!-- 附件存储：存储方式（仅管理员）/ 用量 / 附件列表 -->
      <section v-else-if="section === 'attachments'" class="snapshot-page">
        <div class="card">
          <div class="card__head">
            <div>
              <h2 class="card__title">附件存储</h2>
              <span class="card__hint">仅管理员可更改；切换方式只影响之后新上传的附件</span>
            </div>
          </div>
          <form class="card__body form-stack" @submit.prevent="saveAttachmentSetting">
            <div class="storage-mode-list" role="radiogroup" aria-label="附件存储方式">
              <label class="storage-mode" :class="{ 'is-active': storageDraft.mode === 'LOCAL_FS' }">
                <input v-model="storageDraft.mode" class="storage-mode__radio" type="radio" name="storage-mode" value="LOCAL_FS" />
                <span class="storage-mode__body">
                  <span class="storage-mode__name">本地文件系统 <span class="chip chip--outline">默认 · 推荐</span></span>
                  <span class="storage-mode__hint">将新附件保存在服务器文件系统中。新实例默认使用这种方式</span>
                </span>
              </label>
              <label class="storage-mode" :class="{ 'is-active': storageDraft.mode === 'DATABASE' }">
                <input v-model="storageDraft.mode" class="storage-mode__radio" type="radio" name="storage-mode" value="DATABASE" />
                <span class="storage-mode__body">
                  <span class="storage-mode__name">数据库</span>
                  <span class="storage-mode__hint">将附件二进制内容直接存入应用数据库。</span>
                </span>
              </label>
            </div>
            <label v-if="storageDraft.mode === 'LOCAL_FS'" class="field">
              <span>附件目录</span>
              <input v-model="storageDraft.localDir" class="control" type="text" placeholder="./data/attachments 或 /var/lib/aireview/attachments" />
            </label>
            <label class="field">
              <span>单附件上限（MB）</span>
              <input v-model.number="storageDraft.maxSizeMb" class="control" type="number" min="1" max="200" />
            </label>
            <p class="modal__hint">切换到数据库模式会让数据库与备份归档增大；已存附件仍按各自原方式读取，不受影响。</p>
            <div class="card__foot">
              <div class="spacer" />
              <button class="btn btn-primary btn-sm" type="submit" :disabled="attachmentStorage.busy">保存存储方式</button>
            </div>
          </form>
        </div>

        <div class="card">
          <div class="card__head">
            <div>
              <h2 class="card__title">存储概览</h2>
              <span class="card__hint">按附件自身记录的方式统计，不随当前配置变化</span>
            </div>
          </div>
          <div class="card__body">
            <p v-if="attachmentStorage.status !== null && !attachmentStorage.status.directoryWritable" class="form-error">
              附件目录无法写入：{{ attachmentStorage.status.localDir }}。请确认该路径是目录，且运行服务的账号对其有写权限。
            </p>
            <div v-if="attachmentStorage.status !== null" class="snapshot-grid">
              <div class="snapshot-stat"><span>当前方式</span><strong>{{ attachmentStorage.status.mode === 'DATABASE' ? '数据库' : '本地文件系统' }}</strong></div>
              <div class="snapshot-stat"><span>文件系统</span><strong>{{ attachmentStorage.status.fsCount }} 个 · {{ formatBytes(attachmentStorage.status.fsBytes) }}</strong></div>
              <div class="snapshot-stat"><span>数据库</span><strong>{{ attachmentStorage.status.dbCount }} 个 · {{ formatBytes(attachmentStorage.status.dbBytes) }}</strong></div>
            </div>
            <p v-if="attachmentStorage.status !== null" class="snapshot-line">
              附件目录 <code>{{ attachmentStorage.status.localDir }}</code>
              <span class="chip chip--outline">{{ attachmentStorage.status.directoryWritable ? '可写' : '不可写' }}</span>
            </p>
          </div>
        </div>

        <div class="card">
          <div class="card__head">
            <div>
              <h2 class="card__title">我的附件</h2>
              <span class="card__hint">可按当前存储方式上传；下载不区分存储位置</span>
            </div>
            <label class="btn btn-primary btn-sm" :class="{ 'is-disabled': uploadBusy }">
              {{ uploadBusy ? '上传中…' : '上传附件' }}
              <input type="file" class="visually-hidden" :disabled="uploadBusy" @change="doUploadAttachment" />
            </label>
          </div>
          <div class="card__body">
            <p v-if="attachmentStorage.items.length === 0" class="panel-empty">还没有附件，点右上角「上传附件」添加第一个。</p>
            <table v-else class="table">
              <thead>
                <tr><th>文件名</th><th>大小</th><th>存储方式</th><th>上传时间</th><th>操作</th></tr>
              </thead>
              <tbody>
                <tr v-for="item in attachmentStorage.items" :key="item.id">
                  <td>{{ item.originalName }}</td>
                  <td>{{ formatBytes(item.sizeBytes) }}</td>
                  <td><span class="chip chip--outline">{{ item.storageMode === 'DATABASE' ? '数据库' : '文件系统' }}</span></td>
                  <td>{{ formatTime(item.createdAt) }}</td>
                  <td>
                    <button class="btn btn-ghost btn-sm" type="button" @click="doDownloadAttachment(item)">下载</button>
                    <button class="btn btn-danger btn-sm" type="button" @click="doRemoveAttachment(item)">删除</button>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>

        <div v-if="switchOpen && pendingMode !== null" class="modal-mask" @click.self="switchOpen = false">
          <div class="modal card" role="dialog" aria-modal="true" aria-labelledby="switch-title">
            <div class="card__head">
              <h2 id="switch-title" class="card__title">{{ pendingMode === 'DATABASE' ? '切换到数据库存储？' : '切换到本地文件系统？' }}</h2>
              <button class="btn btn-ghost btn-sm" type="button" @click="switchOpen = false">关闭</button>
            </div>
            <div class="card__body form-stack">
              <p v-if="pendingMode === 'LOCAL_FS'" class="modal__hint">
                将新附件保存在服务器文件系统中。新实例默认使用这种方式。注意：容器部署必须挂载持久卷到附件目录，否则重建后文件丢失；已存附件不受影响，仍按各自原方式读取。
              </p>
              <p v-else class="modal__hint">
                将附件二进制内容直接存入应用数据库。注意：数据库体积与备份归档会增大，单附件上限 {{ storageDraft.maxSizeMb }}MB；已存附件不受影响，仍按各自原方式读取。
              </p>
            </div>
            <div class="card__foot">
              <div class="spacer" />
              <button class="btn btn-ghost btn-sm" type="button" @click="switchOpen = false">取消</button>
              <button class="btn btn-primary btn-sm" type="button" @click="commitAttachmentSetting">确认切换</button>
            </div>
          </div>
        </div>
      </section>

      <!-- 日志中心：运行日志 / 登录日志 / 操作日志 -->
      <section v-else-if="section === 'logs'" class="card">
        <!-- 卡片头部 -->
        <div class="card__head">
          <h2 class="card__title">日志中心</h2>
          <!-- 根据当前标签页显示对应总条数 -->
          <span class="card__hint">
            {{ logTab === 'runtime' ? `共 ${logTotal} 条` : logTab === 'login' ? `共 ${loginLogTotal} 条` : `共 ${operationLogTotal} 条` }}
          </span>
          <!-- 占位撑开空间 -->
          <div class="spacer" />
          <!-- 刷新按钮：任一标签页加载中则禁用 -->
          <button
            class="btn btn-ghost btn-sm"
            type="button"
            :disabled="logLoading || loginLogLoading || operationLogLoading"
            @click="refreshActiveLogs"
          >
            {{ (logLoading || loginLogLoading || operationLogLoading) ? '加载中…' : '刷新' }}
          </button>
        </div>
        <div class="card__body">
          <!-- 三个标签页切换 -->
          <div class="log-tabs" role="tablist">
            <button
              v-for="tab in LOG_TABS"
              :key="tab.id"
              class="log-tab"
              :class="{ 'is-active': logTab === tab.id }"
              type="button"
              role="tab"
              :aria-selected="logTab === tab.id"
              @click="switchLogTab(tab.id)"
            >
              {{ tab.label }}
            </button>
          </div>

          <!-- 运行日志 -->
          <div v-if="logTab === 'runtime'">
            <!-- 筛选工具条 -->
            <div class="log-toolbar">
              <!-- 级别下拉 -->
              <select v-model="logLevel" class="control" aria-label="日志级别" @change="applyLogFilters">
                <option value="ALL">全部级别</option>
                <option value="INFO">INFO</option>
                <option value="WARN">WARN</option>
                <option value="ERROR">ERROR</option>
              </select>
              <!-- 关键字输入 -->
              <input v-model="logKeyword" class="control" type="text" placeholder="关键字搜索" @keyup.enter="applyLogFilters" />
              <!-- traceId 输入 -->
              <input v-model="logTraceId" class="control mono" type="text" placeholder="traceId" @keyup.enter="applyLogFilters" />
              <!-- 筛选按钮 -->
              <button class="btn btn-ghost btn-sm" type="button" @click="applyLogFilters">筛选</button>
            </div>

            <!-- 空态提示 -->
            <p v-if="logItems.length === 0 && !logLoading" class="panel-empty">暂无日志</p>
            <!-- 运行日志列表 -->
            <div v-else class="log-list">
              <div v-for="(item, index) in logItems" :key="`${index}-${item.timestamp}`" class="log-row">
                <!-- 元信息行：时间、级别、traceId -->
                <div class="log-row__meta">
                  <span class="log-row__time mono">{{ item.timestamp || '—' }}</span>
                  <span class="log-level" :class="logLevelClass(item.level)">{{ item.level }}</span>
                  <span v-if="item.traceId" class="log-row__trace mono" :title="item.traceId">{{ item.traceId }}</span>
                </div>
                <!-- 正文行：logger + 消息 -->
                <div class="log-row__body">
                  <span class="log-row__logger mono">{{ item.logger || '—' }}</span>
                  <!-- 点击可展开/收起完整消息 -->
                  <div
                    class="log-row__message"
                    :class="{ 'is-expanded': expandedLog === index }"
                    :title="item.message"
                    @click="toggleLog(index)"
                  >{{ item.message }}</div>
                </div>
              </div>
            </div>

            <!-- 加载更多按钮（仅还有更多时显示） -->
            <div v-if="logHasMore" class="log-more">
              <button class="btn btn-ghost btn-sm" type="button" :disabled="logLoading" @click="loadMoreLogs">
                {{ logLoading ? '加载中…' : '加载更多' }}
              </button>
            </div>
          </div>

          <!-- 登录日志 -->
          <div v-else-if="logTab === 'login'">
            <!-- 筛选工具条 -->
            <div class="log-toolbar">
              <!-- 用户名 -->
              <input
                v-model="loginFilters.username"
                class="control"
                type="text"
                placeholder="用户名"
                @keyup.enter="applyLoginFilters"
              />
              <!-- 登录方式 -->
              <select v-model="loginFilters.loginType" class="control" aria-label="登录方式" @change="applyLoginFilters">
                <option value="">全部方式</option>
                <option value="PASSWORD">密码登录</option>
                <option value="SSO">SSO 登录</option>
              </select>
              <!-- 登录结果 -->
              <select v-model="loginFilters.success" class="control" aria-label="登录结果" @change="applyLoginFilters">
                <option value="">全部结果</option>
                <option value="true">成功</option>
                <option value="false">失败</option>
              </select>
              <!-- 说明 / IP 关键字 -->
              <input
                v-model="loginFilters.keyword"
                class="control"
                type="text"
                placeholder="说明 / IP 关键字"
                @keyup.enter="applyLoginFilters"
              />
              <!-- 筛选按钮 -->
              <button class="btn btn-ghost btn-sm" type="button" @click="applyLoginFilters">筛选</button>
            </div>

            <!-- 空态提示 -->
            <p v-if="loginLogItems.length === 0 && !loginLogLoading" class="panel-empty">暂无登录日志</p>
            <!-- 登录日志表格 -->
            <div v-else class="log-table-wrap">
              <table class="log-table">
                <thead>
                  <tr>
                    <th>时间</th>
                    <th>用户名</th>
                    <th>方式</th>
                    <th>结果</th>
                    <th>客户端 IP</th>
                    <th>说明</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="item in loginLogItems" :key="item.id">
                    <td class="mono">{{ item.createdAt }}</td>
                    <td>{{ item.username || '—' }}</td>
                    <td>{{ loginTypeLabel(item.loginType) }}</td>
                    <!-- 成功/失败徽标 -->
                    <td>
                      <span class="log-result" :class="item.success ? 'is-ok' : 'is-bad'">
                        {{ item.success ? '成功' : '失败' }}
                      </span>
                    </td>
                    <td class="mono">{{ item.clientIp || '—' }}</td>
                    <!-- 说明列：超长省略，悬停看全文 -->
                    <td class="log-table__message" :title="item.message || ''">{{ item.message || '—' }}</td>
                  </tr>
                </tbody>
              </table>
            </div>

            <!-- 分页（超过一页才显示） -->
            <div v-if="loginLogTotalPages > 1" class="log-pager">
              <button
                class="btn btn-ghost btn-sm"
                type="button"
                :disabled="loginLogLoading || loginLogPage <= 1"
                @click="loadLoginLogs(loginLogPage - 1)"
              >上一页</button>
              <span class="muted">{{ loginLogPage }} / {{ loginLogTotalPages }}</span>
              <button
                class="btn btn-ghost btn-sm"
                type="button"
                :disabled="loginLogLoading || loginLogPage >= loginLogTotalPages"
                @click="loadLoginLogs(loginLogPage + 1)"
              >下一页</button>
            </div>
          </div>

          <!-- 操作日志 -->
          <div v-else>
            <!-- 筛选工具条 -->
            <div class="log-toolbar">
              <!-- 模块 -->
              <input
                v-model="operationFilters.module"
                class="control"
                type="text"
                placeholder="模块，如 笔记"
                @keyup.enter="applyOperationFilters"
              />
              <!-- 操作人 -->
              <input
                v-model="operationFilters.username"
                class="control"
                type="text"
                placeholder="操作人"
                @keyup.enter="applyOperationFilters"
              />
              <!-- 操作结果 -->
              <select v-model="operationFilters.success" class="control" aria-label="操作结果" @change="applyOperationFilters">
                <option value="">全部结果</option>
                <option value="true">成功</option>
                <option value="false">失败</option>
              </select>
              <!-- 动作 / 路径关键字 -->
              <input
                v-model="operationFilters.keyword"
                class="control"
                type="text"
                placeholder="动作 / 路径关键字"
                @keyup.enter="applyOperationFilters"
              />
              <!-- 筛选按钮 -->
              <button class="btn btn-ghost btn-sm" type="button" @click="applyOperationFilters">筛选</button>
            </div>

            <!-- 空态提示 -->
            <p v-if="operationLogItems.length === 0 && !operationLogLoading" class="panel-empty">
              暂无操作日志。新建 / 修改 / 删除笔记、提问、上传资料、修改配置等写操作会自动记录；纯浏览不会产生操作日志。
            </p>
            <!-- 操作日志表格 -->
            <div v-else class="log-table-wrap">
              <table class="log-table">
                <thead>
                  <tr>
                    <th>时间</th>
                    <th>操作人</th>
                    <th>模块</th>
                    <th>动作</th>
                    <th>结果</th>
                    <th>耗时</th>
                    <th>客户端 IP</th>
                  </tr>
                </thead>
                <tbody>
                  <!-- 每条操作日志一个模板，展开时额外渲染详情行 -->
                  <template v-for="(item, index) in operationLogItems" :key="item.id">
                    <!-- 主行：点击展开/收起详情 -->
                    <tr class="is-clickable" @click="toggleOperation(index)">
                      <td class="mono">{{ item.createdAt }}</td>
                      <td>{{ item.username || (item.userId ? `用户#${item.userId}` : '匿名') }}</td>
                      <td>{{ item.module }}</td>
                      <td>{{ item.action }}</td>
                      <!-- 成功/失败徽标 -->
                      <td>
                        <span class="log-result" :class="item.success ? 'is-ok' : 'is-bad'">
                          {{ item.success ? '成功' : '失败' }}
                        </span>
                      </td>
                      <td class="mono">{{ item.durationMs }} ms</td>
                      <td class="mono">{{ item.clientIp || '—' }}</td>
                    </tr>
                    <!-- 详情行：展开时显示请求、参数、失败原因、状态码、traceId -->
                    <tr v-if="expandedOperation === index" class="log-detail">
                      <td colspan="7">
                        <p><span class="log-detail__label">请求</span><span class="mono">{{ item.httpMethod }} {{ item.uri }}</span></p>
                        <p v-if="item.params"><span class="log-detail__label">参数</span><span class="mono">{{ item.params }}</span></p>
                        <p v-if="item.errorMessage"><span class="log-detail__label">失败原因</span><span>{{ item.errorMessage }}</span></p>
                        <p><span class="log-detail__label">状态码</span><span class="mono">{{ item.statusCode ?? '—' }}</span></p>
                        <p><span class="log-detail__label">traceId</span><span class="mono">{{ item.traceId || '—' }}</span></p>
                      </td>
                    </tr>
                  </template>
                </tbody>
              </table>
            </div>

            <!-- 分页（超过一页才显示） -->
            <div v-if="operationLogTotalPages > 1" class="log-pager">
              <button
                class="btn btn-ghost btn-sm"
                type="button"
                :disabled="operationLogLoading || operationLogPage <= 1"
                @click="loadOperationLogs(operationLogPage - 1)"
              >上一页</button>
              <span class="muted">{{ operationLogPage }} / {{ operationLogTotalPages }}</span>
              <button
                class="btn btn-ghost btn-sm"
                type="button"
                :disabled="operationLogLoading || operationLogPage >= operationLogTotalPages"
                @click="loadOperationLogs(operationLogPage + 1)"
              >下一页</button>
            </div>
          </div>
        </div>
      </section>

    </div>

    <!-- 新增成员弹窗 -->
    <div v-if="creating" class="modal-mask" @click.self="closeCreate">
      <div class="modal card" role="dialog" aria-modal="true" aria-labelledby="create-title">
        <div class="card__head">
          <h2 id="create-title" class="card__title">新增成员</h2>
          <button class="btn btn-ghost btn-sm" type="button" @click="closeCreate">关闭</button>
        </div>
        <div class="card__body">
          <p v-if="error !== ''" class="form-error">{{ error }}</p>
          <label class="field">
            <span>登录用户名</span>
            <input v-model="createForm.username" class="control" type="text" maxlength="32" placeholder="3-32 位，字母、数字与下划线" />
          </label>
          <label class="field">
            <span>初始密码</span>
            <input v-model="createForm.password" class="control" type="password" autocomplete="new-password" placeholder="6-64 位" />
          </label>
          <p class="modal__hint">新成员以「成员」角色创建，创建后可在列表里提权为管理员。</p>
        </div>
        <div class="card__foot">
          <div class="spacer" />
          <button class="btn btn-ghost btn-sm" type="button" @click="closeCreate">取消</button>
          <button class="btn btn-primary btn-sm" type="button" :disabled="savingCreate" @click="saveCreate">
            {{ savingCreate ? '创建中…' : '创建成员' }}
          </button>
        </div>
      </div>
    </div>

    <!-- 更新成员弹窗 -->
    <div v-if="editingUser !== null" class="modal-mask" @click.self="closeEdit">
      <div class="modal card" role="dialog" aria-modal="true" aria-labelledby="edit-title">
        <div class="card__head">
          <h2 id="edit-title" class="card__title">更新成员 · @{{ editingUser.username }}</h2>
          <button class="btn btn-ghost btn-sm" type="button" @click="closeEdit">关闭</button>
        </div>
        <div class="card__body">
          <p v-if="error !== ''" class="form-error">{{ error }}</p>
          <div class="field">
            <span>角色（提权 / 降权）</span>
            <div class="seg" role="group" aria-label="成员角色">
              <button type="button" class="seg__item" :class="{ 'is-active': editForm.role === 'ROLE_USER' }" @click="editForm.role = 'ROLE_USER'">设为成员</button>
              <button type="button" class="seg__item" :class="{ 'is-active': editForm.role === 'ROLE_ADMIN' }" @click="editForm.role = 'ROLE_ADMIN'">设为管理员</button>
            </div>
          </div>
          <label class="field">
            <span>修改用户名</span>
            <input v-model="editForm.username" class="control" type="text" maxlength="32" placeholder="3-32 位" />
          </label>
          <label class="field">
            <span>修改密码（留空则不修改）</span>
            <input v-model="editForm.password" class="control" type="password" autocomplete="new-password" placeholder="6-64 位" />
          </label>
          <p class="modal__hint">用户名、密码或角色变更后，该成员的旧会话会立即失效，需要重新登录。</p>
        </div>
        <div class="card__foot">
          <div class="spacer" />
          <button class="btn btn-ghost btn-sm" type="button" @click="closeEdit">取消</button>
          <button class="btn btn-primary btn-sm" type="button" :disabled="savingEdit" @click="saveEdit">
            {{ savingEdit ? '保存中…' : '保存更新' }}
          </button>
        </div>
      </div>
    </div>

    <!-- 通用结果弹窗（测试连通性 / 保存配置共用） -->
    <div v-if="resultDialog !== null" class="modal-mask" @click.self="resultDialog = null">
      <div class="modal card test-result" role="alertdialog" aria-modal="true" aria-labelledby="test-result-title">
        <div class="test-result__body">
          <span class="test-result__icon" :class="resultDialog.success ? 'is-ok' : 'is-fail'">
            <svg v-if="resultDialog.success" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M20 6 9 17l-5-5" /></svg>
            <svg v-else viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M18 6 6 18M6 6l12 12" /></svg>
          </span>
          <div class="test-result__text">
            <h2 id="test-result-title" class="test-result__title">{{ resultDialog.title }}</h2>
            <p class="test-result__message">{{ resultDialog.message }}</p>
          </div>
        </div>
        <div class="card__foot">
          <div class="spacer" />
          <button class="btn btn-primary btn-sm" type="button" @click="resultDialog = null">知道了</button>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.admin-shell {
  width: 100%;
  max-width: 1120px;
  margin: 0 auto;
}

.content {
  display: flex;
  flex-direction: column;
  gap: var(--space-5);
  min-width: 0;
}

.form-notice {
  margin: 0;
  padding: 10px 14px;
  border: 1px solid color-mix(in srgb, var(--success) 24%, transparent);
  border-radius: var(--radius);
  background: var(--success-soft);
  color: var(--success);
  font-size: 14px;
}

.policies {
  display: flex;
  flex-direction: column;
}

.policy {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-5);
  padding: var(--space-4) var(--space-5);
  border-bottom: 1px solid var(--border);
}

.policy:last-child {
  border-bottom: none;
}

.policy__text {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.policy__name {
  font-size: 14px;
  font-weight: 500;
  color: var(--fg);
}

.policy__hint {
  margin-top: 3px;
  color: var(--fg-muted);
  font-size: 12px;
  line-height: 1.6;
}

.switch {
  flex: none;
  width: 38px;
  height: 22px;
  padding: 2px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-pill);
  background: var(--bg-soft);
  transition: background-color var(--dur) var(--ease), border-color var(--dur) var(--ease);
}

.switch__dot {
  display: block;
  width: 16px;
  height: 16px;
  border-radius: 50%;
  background: var(--bg);
  box-shadow: var(--shadow-xs);
  transition: transform var(--dur) var(--ease);
}

.switch.is-on {
  border-color: var(--accent);
  background: var(--accent);
}

.switch.is-on .switch__dot {
  transform: translateX(16px);
}

.form-stack {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}

.form-stack .policy {
  padding: var(--space-3) 0;
}

.card__foot {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  padding: var(--space-3) var(--space-5);
  border-top: 1px solid var(--border);
  background: var(--bg-sunken);
  border-radius: 0 0 var(--radius-lg) var(--radius-lg);
}

.form-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: var(--space-3) var(--space-4);
  padding: var(--space-5);
  border-bottom: 1px solid var(--border);
  background: var(--bg-sunken);
}

.form-col {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.form-col--wide {
  grid-column: 1 / -1;
}

.form-grid textarea.control {
  min-height: 68px;
}

.form-actions {
  grid-column: 1 / -1;
  display: flex;
  gap: var(--space-2);
}

.panel-empty {
  padding: var(--space-6) var(--space-5);
  color: var(--fg-subtle);
  font-size: 13px;
}

.cell-strong {
  font-weight: 500;
}

/* 行内「初始管理员」小标签，跟随昵称同行显示 */
.chip--inline {
  height: 19px;
  margin-left: 6px;
  padding: 0 6px;
  font-size: 12px;
  font-weight: 400;
  vertical-align: middle;
}

.cell-muted {
  color: var(--fg-muted);
  font-size: 13px;
}

.col-action {
  width: 132px;
  text-align: right;
  white-space: nowrap;
}

.user-cell {
  display: flex;
  align-items: center;
  gap: var(--space-2);
}

.user-cell__text {
  display: flex;
  flex-direction: column;
  line-height: 1.35;
}

.modal-mask {
  position: fixed;
  inset: 0;
  z-index: 50;
  display: grid;
  place-items: center;
  padding: var(--space-5);
  background: color-mix(in srgb, var(--fg) 38%, transparent);
}

.modal {
  width: min(460px, 100%);
  max-height: 90vh;
  overflow-y: auto;
  box-shadow: var(--shadow-lg);
}

/* ---- 保存状态灯 ---- */
.save-state {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  flex: none;
}

.save-state__dot {
  width: 9px;
  height: 9px;
  border-radius: 50%;
  box-shadow: 0 0 0 3px color-mix(in srgb, currentColor 16%, transparent);
}

.save-state.is-success .save-state__dot { background: var(--success); color: var(--success); }
.save-state.is-failed .save-state__dot { background: var(--danger); color: var(--danger); }
.save-state.is-unsaved .save-state__dot { background: #d97706; color: #d97706; }

/* ---- 通用结果弹窗（测试 / 保存） ---- */
.test-result {
  width: min(400px, 100%);
}

.test-result__body {
  display: flex;
  align-items: flex-start;
  gap: var(--space-3);
  padding: var(--space-5) var(--space-5) var(--space-4);
}

.test-result__icon {
  flex: none;
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  border-radius: 50%;
}

.test-result__icon svg {
  width: 20px;
  height: 20px;
}

.test-result__icon.is-ok {
  background: var(--success-soft);
  color: var(--success);
}

.test-result__icon.is-fail {
  background: var(--danger-soft);
  color: var(--danger);
}

.test-result__title {
  margin: 0 0 var(--space-1);
  font-size: 16px;
  font-weight: 650;
}

.test-result__message {
  margin: 0;
  color: var(--fg-muted);
  font-size: 13px;
  line-height: 1.6;
  word-break: break-word;
}

.modal__hint {
  margin: 0;
  padding: var(--space-3);
  border-radius: var(--radius);
  background: var(--bg-sunken);
  color: var(--fg-muted);
  font-size: 12px;
  line-height: 1.6;
}

/* ---- 数据快照 ---- */
.snapshot-page {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}

.snapshot-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(160px, 1fr));
  gap: var(--space-3);
}

.snapshot-stat {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: var(--space-3) var(--space-4);
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg-soft);
}

.snapshot-stat span {
  color: var(--fg-muted);
  font-size: 12px;
}

.snapshot-stat strong {
  font-size: 16px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.snapshot-line,
.task-line {
  margin: var(--space-3) 0 0;
  color: var(--fg-muted);
  font-size: 12px;
}

.task-line {
  color: var(--accent);
}

.snapshot-line code {
  font-family: var(--font-mono, monospace);
}

.btn-danger {
  color: var(--danger);
  border-color: var(--danger);
}

.storage-mode-list {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}

.storage-mode {
  display: flex;
  align-items: flex-start;
  gap: var(--space-3);
  padding: var(--space-3) var(--space-4);
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg);
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease);
}

.storage-mode:hover {
  border-color: var(--border-strong);
}

.storage-mode.is-active {
  border-color: var(--accent);
  background: var(--accent-soft);
}

.storage-mode__radio {
  flex: none;
  margin: 3px 0 0;
  accent-color: var(--accent);
}

.storage-mode__body {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.storage-mode__name {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  font-size: 14px;
  font-weight: 600;
  color: var(--fg);
}

.storage-mode__hint {
  color: var(--fg-muted);
  font-size: 12px;
  line-height: 1.6;
}

.visually-hidden {
  position: absolute;
  width: 1px;
  height: 1px;
  padding: 0;
  margin: -1px;
  overflow: hidden;
  clip: rect(0, 0, 0, 0);
  white-space: nowrap;
  border: 0;
}

.btn.is-disabled {
  opacity: 0.6;
  pointer-events: none;
}

/* ---- 运行日志 ---- */
/* 筛选工具条：横向排列，底部描边，下沉背景 */
.log-toolbar {
  display: flex;
  gap: var(--space-2);
  padding: var(--space-4) var(--space-5);
  border-bottom: 1px solid var(--border);
  background: var(--bg-sunken);
}

/* 工具条里的下拉：固定宽度 */
.log-toolbar select {
  flex: none;
  width: 132px;
}

/* 工具条里的输入框：占据剩余宽度 */
.log-toolbar input {
  flex: 1;
  min-width: 0;
}

/* 运行日志列表：纵向排列 */
.log-list {
  display: flex;
  flex-direction: column;
}

/* 单条日志行 */
.log-row {
  padding: var(--space-3) var(--space-5);
  border-bottom: 1px solid var(--border);
}

/* 最后一行去掉底部描边 */
.log-row:last-child {
  border-bottom: none;
}

/* 元信息行：时间、级别、traceId */
.log-row__meta {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  margin-bottom: 4px;
}

/* 时间戳 */
.log-row__time {
  color: var(--fg-muted);
  font-size: 12px;
}

/* 级别徽标 */
.log-level {
  flex: none;
  padding: 1px 7px;
  border-radius: var(--radius-sm);
  font-size: 12px;
  font-weight: 600;
}

/* INFO 级别徽标 */
.log-level--info {
  color: var(--fg);
  background: var(--bg-soft);
}

/* WARN 级别徽标 */
.log-level--warn {
  color: var(--warning);
  background: var(--warning-soft);
}

/* ERROR 级别徽标 */
.log-level--error {
  color: var(--danger);
  background: var(--danger-soft);
}

/* traceId：超长省略 */
.log-row__trace {
  max-width: 260px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--fg-subtle);
  font-size: 12px;
}

/* 正文区：logger + 消息 */
.log-row__body {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

/* logger 名 */
.log-row__logger {
  color: var(--fg-muted);
  font-size: 12px;
}

/* 消息：默认单行省略，可点击展开 */
.log-row__message {
  color: var(--fg);
  font-size: 13px;
  line-height: 1.5;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  cursor: pointer;
}

/* 展开状态：保留换行并允许换行 */
.log-row__message.is-expanded {
  white-space: pre-wrap;
  word-break: break-all;
  overflow: visible;
}

/* 加载更多按钮容器 */
.log-more {
  display: flex;
  justify-content: center;
  padding: var(--space-3) var(--space-5);
  border-top: 1px solid var(--border);
}

/* ---- 日志中心：运行 / 登录 / 操作 ---- */
/* 标签页容器 */
.log-tabs {
  display: flex;
  gap: 4px;
  padding: var(--space-3) var(--space-5) 0;
  border-bottom: 1px solid var(--border);
}

/* 单个标签页按钮 */
.log-tab {
  padding: 8px 14px;
  border: none;
  border-bottom: 2px solid transparent;
  background: transparent;
  color: var(--fg-muted);
  font-size: 13px;
  cursor: pointer;
}

/* 标签页悬停 */
.log-tab:hover {
  color: var(--fg);
}

/* 激活的标签页：底部强调线 + 加粗 */
.log-tab.is-active {
  border-bottom-color: var(--accent);
  color: var(--fg);
  font-weight: 600;
}

/* 表格容器：允许横向滚动 */
.log-table-wrap {
  overflow-x: auto;
}

/* 日志表格 */
.log-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}

/* 表头单元格 */
.log-table th {
  padding: 10px var(--space-4);
  border-bottom: 1px solid var(--border);
  background: var(--bg-sunken);
  color: var(--fg-muted);
  font-size: 12px;
  font-weight: 600;
  text-align: left;
  white-space: nowrap;
}

/* 表格数据单元格 */
.log-table td {
  padding: 9px var(--space-4);
  border-bottom: 1px solid var(--border);
  vertical-align: top;
}

/* 最后一行去掉底部描边 */
.log-table tr:last-child td {
  border-bottom: none;
}

/* 可点击行（操作日志主行） */
.log-table tr.is-clickable {
  cursor: pointer;
}

/* 可点击行悬停高亮 */
.log-table tr.is-clickable:hover td {
  background: var(--bg-soft);
}

/* 说明列：限宽省略 */
.log-table__message {
  max-width: 320px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* 成功/失败结果徽标 */
.log-result {
  display: inline-block;
  padding: 1px 8px;
  border-radius: var(--radius-sm);
  font-size: 12px;
  font-weight: 600;
}

/* 成功徽标 */
.log-result.is-ok {
  color: var(--success);
  background: var(--success-soft);
}

/* 失败徽标 */
.log-result.is-bad {
  color: var(--danger);
  background: var(--danger-soft);
}

/* 操作日志详情行 */
.log-detail td {
  background: var(--bg-sunken);
  font-size: 12px;
}

/* 详情行里的每条信息 */
.log-detail p {
  display: flex;
  gap: 8px;
  margin: 2px 0;
}

/* 详情信息标签 */
.log-detail__label {
  flex: none;
  width: 64px;
  color: var(--fg-muted);
}

/* 详情行里的等宽文本允许换行 */
.log-detail .mono {
  white-space: pre-wrap;
  word-break: break-all;
}

/* 分页条 */
.log-pager {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: var(--space-2);
  padding: var(--space-3) var(--space-5);
  border-top: 1px solid var(--border);
}

@media (max-width: 720px) {
  .form-grid {
    grid-template-columns: 1fr;
  }

  .card {
    overflow-x: auto;
  }

  /* 保证操作列不被压缩，改为横向滚动查看 */
  .table {
    min-width: 660px;
  }
}
</style>
