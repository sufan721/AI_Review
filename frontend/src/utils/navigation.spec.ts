import { describe, expect, it } from 'vitest'
import { activeNavTo, isNavActive } from './navigation'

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
