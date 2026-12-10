export type UserBrief = {
  id: number
  username: string
  nickname: string | null
  avatarUrl: string | null
  // 后端 UserBriefVO.displayName() 不是 getter，不会被 Jackson 序列化；
  // 展示名需由 nickname / username 自行兜底，因此这里声明为可选。
  displayName?: string | null
}

export type Message = {
  id: number
  conversationId: number
  senderId: number
  content: string
  createdAt: string
}

export type Conversation = {
  id: number
  peer: UserBrief
  latestMessage: string
  unreadCount: number
  updatedAt: string
}

export type MessageEvent = {
  type: 'new_message'
  conversationId: number
  message: Message
}
