export type UserBrief = {
  id: number
  username: string
  nickname: string | null
  avatarUrl: string | null
  displayName: string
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
