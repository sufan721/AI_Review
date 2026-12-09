/**
 * 将后端时间统一按北京时间展示。
 *
 * 后端对 LocalDateTime 通常返回 `yyyy-MM-dd HH:mm:ss` 裸值，这里视为数据库已按
 * Asia/Shanghai 会话时区写入，不再按浏览器本地时区重复偏移；仅当值本身带
 * Z 或 +08:00 这类时区标记时才做真实时区换算。
 */
export function formatBeijingTime(value: string | null | undefined): string {
  if (value == null || value.trim() === '') return ''
  const text = value.trim()
  const hasZone = /(?:Z|[+-]\d{2}:?\d{2})$/.test(text)
  if (!hasZone) {
    return text.replace('T', ' ').replace(/\.\d+$/, '').slice(0, 19)
  }
  const date = new Date(text)
  if (Number.isNaN(date.getTime())) return text
  const parts = new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hourCycle: 'h23',
  }).formatToParts(date)
  const get = (type: string) => parts.find((part) => part.type === type)?.value ?? '00'
  return `${get('year')}-${get('month')}-${get('day')} ${get('hour')}:${get('minute')}:${get('second')}`
}
