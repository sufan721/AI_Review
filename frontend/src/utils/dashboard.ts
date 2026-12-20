/** 大屏格式化工具：数字统一量级，避免 1200000 这种宽度失控的写法。 */

// 万的数量级常量
const UNIT_WAN = 10_000
// 亿的数量级常量
const UNIT_YI = 100_000_000

/** Token 数：1.2 万 / 3.4 亿；1 万以下保留原值 + 千分位。 */
export function formatTokens(value: number): string {
  // 达到亿级按“亿”展示，保留两位小数
  if (value >= UNIT_YI) return `${(value / UNIT_YI).toFixed(2)} 亿`
  // 达到万级按“万”展示，保留一位小数
  if (value >= UNIT_WAN) return `${(value / UNIT_WAN).toFixed(1)} 万`
  // 万以下四舍五入并加千分位
  return Math.round(value).toLocaleString('zh-CN')
}

/** 字节数：KB / MB / GB，保留一位小数。 */
export function formatBytes(value: number): string {
  // GB 级保留两位小数
  if (value >= 1024 ** 3) return `${(value / 1024 ** 3).toFixed(2)} GB`
  // MB 级保留一位小数
  if (value >= 1024 ** 2) return `${(value / 1024 ** 2).toFixed(1)} MB`
  // KB 级保留一位小数
  if (value >= 1024) return `${(value / 1024).toFixed(1)} KB`
  // 字节直接展示
  return `${Math.round(value)} B`
}

/** 百分比：最多一位小数，超过 100 截断（额度可以超支，但进度条不溢出）。 */
export function formatPercent(value: number): string {
  // 钳到 0~100 再格式化为一位小数
  return `${Math.min(Math.max(value, 0), 100).toFixed(1)}%`
}

/** HH:mm:ss，用于「最后刷新」时间。 */
export function formatClock(value: Date): string {
  // 中文 24 小时制本地时间
  return value.toLocaleTimeString('zh-CN', { hour12: false })
}

/** 最近活跃：今天 / 昨天 / MM-DD。 */
export function formatActiveAt(value: string | null): string {
  // 空值显示占位符
  if (value === null || value === '') return '—'
  // 后端时间用空格分隔日期与时间，先转成 ISO 再解析
  const date = new Date(value.replace(' ', 'T'))
  // 解析失败显示占位符
  if (Number.isNaN(date.getTime())) return '—'
  const now = new Date()
  // 与今天同一天
  const sameDay = date.toDateString() === now.toDateString()
  // 今天只显示“今天 HH:mm”
  if (sameDay) return `今天 ${date.toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })}`
  // 否则显示 MM-DD HH:mm（补齐两位）
  return `${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')} ${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`
}

/** 场景码 -> 中文标签。 */
export function sceneLabel(scene: string): string {
  // 场景码到中文文案的映射
  const map: Record<string, string> = {
    CHAT: '普通聊天',
    RAG: '知识库问答',
    INDEX: '索引嵌入',
    TEST: '连通性测试',
  }
  // 命中映射返回中文，否则原样返回场景码
  return map[scene] ?? scene
}
