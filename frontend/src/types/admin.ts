// 身份提供方（SSO）配置
export type IdentityProvider = {
  uid: string                    // 唯一标识
  name: string                   // 名称
  type: string                   // 类型
  identifierFilter: string | null // 标识过滤规则
  config: string | null          // 配置 JSON
}

// 身份提供方写入载荷
export type IdentityProviderPayload = {
  name: string
  type: string
  identifierFilter?: string | null
  config?: string | null
}

// 实例设置项
export type InstanceSetting = {
  name: string            // 设置名
  value: string | null    // 设置值
  description: string | null // 说明
}

// 实例设置项写入载荷
export type InstanceSettingPayload = {
  value?: string | null
  description?: string | null
}

/** 管理后台用户视图，roles 为当前持有的角色码集合。 */
export type AdminUser = {
  id: number              // 用户 id
  username: string        // 登录名
  nickname: string | null // 昵称
  status: number          // 状态码
  roles: string[]         // 角色码集合
  /** 是否为实例的初始管理员（首位注册账号）：不可被其他管理员更新或删除。 */
  initialAdmin: boolean
}

/** 实例访问与策略开关（对应后端 GeneralSetting）。 */
export type GeneralSetting = {
  disallowUserRegistration: boolean // 禁止注册
  disallowPasswordAuth: boolean     // 禁止密码登录
  forbidChangeUsername: boolean     // 禁止改用户名
  forbidChangeNickname: boolean     // 禁止改昵称
}

/** 实例初始化状态：空库时首位注册者自动成为管理员。 */
export type BootstrapStatus = {
  initialized: boolean
}

/** 大模型配置（对应后端 instance_setting.MODEL，缺失时回退 .env 环境变量默认值）。 */
export type ModelTarget = {
  enabled: boolean // 是否启用
  baseUrl: string  // 接口地址
  apiKey: string   // 密钥
  model: string    // 模型名
}

// 模型配置：嵌入 + 文本两个目标
export type ModelConfig = {
  embedding: ModelTarget
  text: ModelTarget
}

/** TTS 语音合成模型；voice 为空时服务端使用模型默认音色。 */
export type TtsModel = {
  id: string     // 模型 id
  name: string   // 名称
  baseUrl: string// 接口地址
  apiKey: string // 密钥
  model: string  // 模型名
  voice: string  // 音色
  enabled: boolean // 是否启用
}

/** STT 语音转文本模型。 */
export type SttModel = {
  id: string
  name: string
  baseUrl: string
  apiKey: string
  model: string
  enabled: boolean
}

/** 模型连通性测试结果。 */
export type ModelTestResult = {
  success: boolean // 是否成功
  message: string  // 提示消息
}

// —— 日志中心 ——

/** 单条运行日志。raw 为脱敏后的完整日志行。 */
export type LogEntry = {
  timestamp: string      // 时间戳
  level: string          // 级别
  traceId: string | null // 链路 id
  logger: string         // logger 名
  message: string        // 消息（已脱敏）
  raw: string            // 完整行（已脱敏）
}

/** 运行日志分页结果，按时间倒序。 */
export type LogPage = {
  items: LogEntry[] // 当前页条目
  page: number      // 页码
  size: number      // 每页条数
  total: number     // 总条数
  hasMore: boolean  // 是否还有下一页
}

// 运行日志级别筛选联合类型
export type LogLevelFilter = 'ALL' | 'INFO' | 'WARN' | 'ERROR'

/** 单条登录日志（sys_login_log）。 */
export type LoginLogItem = {
  id: number               // 日志 id
  username: string | null  // 用户名
  loginType: string | null // 登录方式
  success: boolean         // 是否成功
  clientIp: string | null  // 客户端 IP
  userAgent: string | null // User-Agent
  message: string | null   // 说明
  createdAt: string        // 发生时间
}

/** 单条操作日志（sys_operation_log）。params 已由后端脱敏并截断。 */
export type OperationLogItem = {
  id: number              // 日志 id
  userId: number | null   // 操作人 id
  username: string | null // 操作人用户名快照
  module: string          // 业务模块
  action: string          // 操作动作
  httpMethod: string      // HTTP 方法
  uri: string             // 请求路径
  params: string | null   // 脱敏参数
  success: boolean        // 是否成功
  statusCode: number | null // 状态码
  errorMessage: string | null // 失败原因
  clientIp: string | null // 客户端 IP
  userAgent: string | null // User-Agent
  durationMs: number      // 耗时（毫秒）
  traceId: string | null  // 链路 id
  createdAt: string       // 发生时间
}

// 日志中心标签页联合类型
export type LogTab = 'runtime' | 'login' | 'operation'

/** 登录日志 / 操作日志的查询条件；空字符串表示不筛选。 */
export type LoginLogFilters = {
  username: string            // 用户名
  loginType: string           // 登录方式
  success: '' | 'true' | 'false' // 成功与否
  keyword: string             // 关键字
}

// 操作日志筛选条件
export type OperationLogFilters = {
  module: string              // 模块
  username: string            // 用户名
  success: '' | 'true' | 'false' // 成功与否
  keyword: string             // 关键字
}
