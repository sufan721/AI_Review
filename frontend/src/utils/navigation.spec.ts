import { describe, expect, it } from 'vitest'
import { activeNavTo, chatNavTarget, isNavActive } from './navigation'

const items = [
  { to: '/notes' },
  { to: '/documents' },
  { to: '/knowledge-bases' },
  { to: '/chats' },
  { to: '/dashboard' },
  { to: '/messages' },
]

describe('isNavActive', () => {
  it('marks the exact path as active', () => {
    expect(isNavActive('/chats', '/chats')).toBe(true)
    expect(isNavActive('/messages', '/messages')).toBe(true)
  })

  it('marks nested paths as active', () => {
    expect(isNavActive('/chats/11', '/chats')).toBe(true)
    expect(isNavActive('/notes/new', '/notes')).toBe(true)
    expect(isNavActive('/knowledge-bases/3/edit', '/knowledge-bases')).toBe(true)
  })

  it('does not match a sibling path that only shares a prefix', () => {
    expect(isNavActive('/notes-archive', '/notes')).toBe(false)
    expect(isNavActive('/messages/draft/notes', '/notes')).toBe(false)
    expect(isNavActive('/settings/profile', '/notes')).toBe(false)
  })
})

describe('activeNavTo', () => {
  it('keeps 问答 marked when the URL points at a conversation detail', () => {
    expect(activeNavTo('/chats/11', items)).toBe('/chats')
    expect(activeNavTo('/chats', items)).toBe('/chats')
  })

  it('marks the right item for other nested pages', () => {
    expect(activeNavTo('/notes/42', items)).toBe('/notes')
    expect(activeNavTo('/knowledge-bases/7', items)).toBe('/knowledge-bases')
    expect(activeNavTo('/dashboard', items)).toBe('/dashboard')
    expect(activeNavTo('/messages', items)).toBe('/messages')
  })

  it('returns null for pages outside the main navigation', () => {
    expect(activeNavTo('/settings/profile', items)).toBeNull()
    expect(activeNavTo('/', items)).toBeNull()
  })
})

describe('chatNavTarget', () => {
  it('keeps the current conversation id so clicking 问答 is a no-op navigation', () => {
    expect(chatNavTarget('/chats/11', '11')).toBe('/chats/11')
    expect(chatNavTarget('/chats/11', 11)).toBe('/chats/11')
    expect(chatNavTarget('/chats/11', ['11'])).toBe('/chats/11')
  })

  it('falls back to /chats when there is no id in the URL', () => {
    expect(chatNavTarget('/chats', undefined)).toBe('/chats')
    expect(chatNavTarget('/chats', '')).toBe('/chats')
  })

  it('returns /chats outside the chat module, including prefix lookalikes', () => {
    expect(chatNavTarget('/notes', '11')).toBe('/chats')
    expect(chatNavTarget('/chats-archive', '11')).toBe('/chats')
    expect(chatNavTarget('/settings/profile', null)).toBe('/chats')
  })
})
