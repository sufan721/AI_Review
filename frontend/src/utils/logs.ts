// 日志级别筛选类型
import type { LogLevelFilter } from '../types/admin'

/** 级别对应的展示样式类：INFO 普通色、WARN 黄、ERROR 红。 */
export function logLevelClass(level: string): string {
  // 转大写后按级别返回对应修饰类
  switch (level.toUpperCase()) {
    // 警告级别
    case 'WARN': return 'log-level--warn'
    // 错误级别
    case 'ERROR': return 'log-level--error'
    // 其余（含 INFO / DEBUG / TRACE）按普通色
    default: return 'log-level--info'
  }
}

// 运行日志查询参数类型
export interface LogQueryParams {
  page?: number                // 页码
  size?: number                // 每页条数
  level?: LogLevelFilter | string // 日志级别
  keyword?: string             // 关键字
  traceId?: string             // 链路 id
}

/** 把日志查询条件拼成查询串；空值不参与，避免向接口传无意义的参数。 */
export function buildLogQuery(params: LogQueryParams): string {
  const query = new URLSearchParams()
  // 以下逐项判断：有值才写入
  if (params.page !== undefined) query.set('page', String(params.page))
  if (params.size !== undefined) query.set('size', String(params.size))
  // 级别为 ALL（不过滤）时不传
  if (params.level && params.level !== 'ALL') query.set('level', params.level)
  // 关键字去空白后非空才传
  if (params.keyword && params.keyword.trim() !== '') query.set('keyword', params.keyword.trim())
  // traceId 去空白后非空才传
  if (params.traceId && params.traceId.trim() !== '') query.set('traceId', params.traceId.trim())
  const qs = query.toString()
  // 有参数加 ?，否则返回空串
  return qs === '' ? '' : `?${qs}`
}
