import { post, request } from './request'
import type { Conversation, Message, UserBrief } from '../types/message'

export const messageApi = {
  searchUsers: (keyword: string) => request<UserBrief[]>(`/api/users/search?keyword=${encodeURIComponent(keyword)}`),
  listConversations: () => request<Conversation[]>('/api/conversations'),
  createConversation: (userId: number) => post<Conversation>('/api/conversations', { userId }),
  messages: (id: number) => request<Message[]>(`/api/conversations/${id}/messages`),
  send: (id: number, content: string) => post<Message>(`/api/conversations/${id}/messages`, { content }),
}
