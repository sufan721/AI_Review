import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { setToken } from '../api/request'
import type { AskResult, ChatMessage, ChatSession } from '../types/chat'
import { useChatSessionsStore } from './chatSessions'

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

function ok(data: unknown) {
  return { code: 0, message: 'OK', data }
}

function stubSequence(...bodies: unknown[]) {
  let index = 0
  const fetchMock = vi.fn().mockImplementation(async () => {
    const body = bodies[Math.min(index, bodies.length - 1)]
    index += 1
    return jsonResponse(body)
  })
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

const session: ChatSession = {
  id: 7,
  mode: 'chat',
  title: '新会话',
  createdAt: '2026-12-08 10:00:00',
  updatedAt: '2026-12-08 10:00:00',
  firstMessageAt: null,
  contextTurns: 3,
  contextSummary: null,
}

const userMessage: ChatMessage = {
  id: 1,
  role: 'user',
  content: '报销标准？',
  createdAt: '2026-12-08 10:01:00',
}

const assistantMessage: ChatMessage = {
  id: 2,
  role: 'assistant',
  content: '根据资料，差旅报销标准为…',
  createdAt: '2026-12-08 10:01:01',
  citations: [
    {
      ordinal: 1,
      chunkId: 'chunk-1',
      resourceType: 'DOCUMENT',
      resourceId: 3,
      resourceName: '报销制度.md',
      contentSnapshot: '差旅报销标准…',
    },
  ],
}

const titledSession: ChatSession = {
  ...session,
  title: '报销标准？',
  firstMessageAt: '2026-12-08 10:01:00',
}

const askResult: AskResult = { userMessage, assistantMessage, session: titledSession }

beforeEach(() => setActivePinia(createPinia()))

afterEach(() => {
  vi.unstubAllGlobals()
  setToken(null)
})

describe('chatSessions store', () => {
  it('loads all sessions and passes keyword to the API', async () => {
    const fetchMock = stubSequence(ok([session, { ...session, id: 8 }]))
    const store = useChatSessionsStore()
    await store.fetchList('报销')

    expect(store.sessions).toHaveLength(2)
    expect(fetchMock.mock.calls[0][0]).toBe('/api/chat/sessions?keyword=%E6%8A%A5%E9%94%80')
  })

  it('creates a session and removes it locally', async () => {
    stubSequence(ok(session), ok(null))
    const store = useChatSessionsStore()
    const created = await store.create()
    expect(created.id).toBe(7)

    await store.remove(7)
    expect(store.sessions).toHaveLength(0)
  })

  it('loads history with saved scope on select', async () => {
    stubSequence(
      ok([session]),
      ok({ messages: [userMessage, assistantMessage], selectedScope: { knowledgeBaseId: 3 } }),
    )
    const store = useChatSessionsStore()
    await store.fetchList()
    await store.select(7)

    expect(store.messages).toHaveLength(2)
    expect(store.scope).toEqual({ knowledgeBaseId: 3 })
    expect(store.currentId).toBe(7)
  })

  it('sends no scope on ask when scope is empty (plain chat)', async () => {
    const fetchMock = stubSequence(ok(askResult))
    const store = useChatSessionsStore()
    store.current = session
    await store.ask('你好')

    expect(fetchMock.mock.calls[0][0]).toBe('/api/chat/sessions/7/messages')
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({ question: '你好' })
    expect(store.messages).toHaveLength(2)
  })

  it('sends selected scope on ask when scope is set (RAG)', async () => {
    const fetchMock = stubSequence(ok(askResult))
    const store = useChatSessionsStore()
    store.current = session
    store.setScope({ knowledgeBaseId: 3 })
    await store.ask('报销标准？')

    expect(fetchMock.mock.calls[0][0]).toBe('/api/chat/sessions/7/messages')
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({
      question: '报销标准？',
      selectedScope: { knowledgeBaseId: 3 },
    })
    expect(store.messages[1].citations?.[0].ordinal).toBe(1)
  })

  it('passes the selected model id through the ask payload', async () => {
    const fetchMock = stubSequence(ok(askResult))
    const store = useChatSessionsStore()
    store.current = session
    store.setScope({ knowledgeBaseId: 3 })
    await store.ask('报销标准？', 'model-b')

    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({
      question: '报销标准？',
      selectedScope: { knowledgeBaseId: 3 },
      modelId: 'model-b',
    })
  })

  it('syncs generated title and first message time back to the session list', async () => {
    const fetchMock = stubSequence(ok(askResult))
    const store = useChatSessionsStore()
    store.current = session
    store.sessions = [session]
    await store.ask('报销标准？')

    expect(fetchMock).toHaveBeenCalledTimes(1)
    expect(store.current?.title).toBe('报销标准？')
    expect(store.current?.firstMessageAt).toBe('2026-12-08 10:01:00')
    expect(store.sessions[0].title).toBe('报销标准？')
    expect(store.sessions[0].firstMessageAt).toBe('2026-12-08 10:01:00')
  })

  it('moves the session to the top after sending a message', async () => {
    stubSequence(ok(askResult))
    const store = useChatSessionsStore()
    store.current = session
    store.sessions = [
      { ...session, id: 9, title: '另一个会话' },
      session,
      { ...session, id: 11, title: '再一个会话' },
    ]

    await store.ask('报销标准？')

    expect(store.sessions.map((item) => item.id)).toEqual([7, 9, 11])
    expect(store.sessions[0].title).toBe('报销标准？')
  })

  it('refuses an empty question without calling the API', async () => {
    const fetchMock = stubSequence(ok(askResult))
    const store = useChatSessionsStore()
    store.current = session
    await expect(store.ask('   ')).rejects.toThrow('请输入问题')
    expect(fetchMock).not.toHaveBeenCalled()
  })

  it('persists scope change immediately via PATCH', async () => {
    const fetchMock = stubSequence(ok({ ...session, selectedScope: '{}' }))
    const store = useChatSessionsStore()
    store.current = session
    await store.persistScope({ knowledgeBaseId: 3 })

    expect(fetchMock.mock.calls[0][0]).toBe('/api/chat/sessions/7')
    expect(fetchMock.mock.calls[0][1].method).toBe('PATCH')
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({ selectedScope: { knowledgeBaseId: 3 } })
    expect(store.scope).toEqual({ knowledgeBaseId: 3 })
  })
})
