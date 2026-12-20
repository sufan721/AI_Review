import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { messageApi } from '../api/message'
import { setToken } from '../api/request'
import type { Message } from '../types/message'
import { useMessagesStore } from './messages'

vi.mock('../api/message', () => ({
  messageApi: {
    listConversations: vi.fn().mockResolvedValue([]),
    messages: vi.fn().mockResolvedValue([]),
    send: vi.fn(),
  },
}))

beforeEach(() => {
  setActivePinia(createPinia())
  setToken('token')
  vi.useFakeTimers()
})

afterEach(() => {
  useMessagesStore().disconnect()
  setToken(null)
  vi.clearAllMocks()
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

function deferred<T>(): { promise: Promise<T>; resolve: (value: T) => void } {
  let resolve!: (value: T) => void
  const promise = new Promise<T>((done) => { resolve = done })
  return { promise, resolve }
}

function message(id: number, conversationId: number): Message {
  return { id, conversationId, senderId: 1, content: String(id), createdAt: '2026-01-01T00:00:00Z' }
}

describe('conversation loading', () => {
  it('does not show an older conversation response after switching', async () => {
    const first = deferred<Message[]>()
    const second = deferred<Message[]>()
    vi.mocked(messageApi.messages).mockReturnValueOnce(first.promise).mockReturnValueOnce(second.promise)
    const store = useMessagesStore()
    store.messages = [message(9, 9)]

    const openFirst = store.openConversation(1)
    expect(store.messages).toEqual([])
    const openSecond = store.openConversation(2)
    second.resolve([message(2, 2)])
    await openSecond
    first.resolve([message(1, 1)])
    await openFirst

    expect(store.activeId).toBe(2)
    expect(store.messages).toEqual([message(2, 2)])
  })

  it('ignores a stale response even when switching away and back to the same conversation', async () => {
    const first = deferred<Message[]>()
    const last = deferred<Message[]>()
    vi.mocked(messageApi.messages)
      .mockReturnValueOnce(first.promise)
      .mockResolvedValueOnce([message(2, 2)])
      .mockReturnValueOnce(last.promise)
    const store = useMessagesStore()

    const oldRequest = store.openConversation(1)
    await store.openConversation(2)
    const newRequest = store.openConversation(1)
    last.resolve([message(3, 1)])
    await newRequest
    first.resolve([message(1, 1)])
    await oldRequest

    expect(store.messages).toEqual([message(3, 1)])
  })
})

describe('sending messages', () => {
  it('keeps a pending message visible during a refresh and replaces it on success', async () => {
    const pending = deferred<Message>()
    vi.mocked(messageApi.send).mockReturnValueOnce(pending.promise)
    vi.mocked(messageApi.messages).mockResolvedValue([])
    const store = useMessagesStore()
    await store.openConversation(1)

    const sending = store.send('hello')
    await store.openConversation(1)
    expect(store.messages).toHaveLength(1)
    expect(store.messages[0]?.content).toBe('hello')
    const saved = { ...message(7, 1), content: 'hello' }
    vi.mocked(messageApi.messages).mockResolvedValue([saved])
    pending.resolve(saved)
    await sending

    expect(store.messages).toEqual([saved])
    expect(store.sending).toBe(false)
  })

  it('ignores a refresh started before a send completed', async () => {
    const pending = deferred<Message>()
    const oldRefresh = deferred<Message[]>()
    vi.mocked(messageApi.send).mockReturnValueOnce(pending.promise)
    vi.mocked(messageApi.messages)
      .mockResolvedValueOnce([])
      .mockReturnValueOnce(oldRefresh.promise)
      .mockResolvedValueOnce([message(7, 1)])
    const store = useMessagesStore()
    await store.openConversation(1)

    const sending = store.send('hello')
    const refresh = store.openConversation(1)
    pending.resolve(message(7, 1))
    await sending
    oldRefresh.resolve([])
    await refresh

    expect(store.messages).toEqual([message(7, 1)])
  })

  it('does not report a successful send as failed when the conversation list refresh fails', async () => {
    vi.mocked(messageApi.send).mockResolvedValueOnce(message(7, 1))
    vi.mocked(messageApi.messages).mockResolvedValue([message(7, 1)])
    vi.mocked(messageApi.listConversations).mockRejectedValueOnce(new Error('offline'))
    const store = useMessagesStore()
    await store.openConversation(1)

    await expect(store.send('hello')).rejects.toThrow('消息已发送，但会话刷新失败')

    expect(store.messages).toEqual([message(7, 1)])
    expect(store.sending).toBe(false)
  })

  it('keeps a confirmed send visible until a refresh includes it', async () => {
    const saved = message(7, 1)
    vi.mocked(messageApi.send).mockResolvedValueOnce(saved)
    vi.mocked(messageApi.messages).mockResolvedValue([])
    const store = useMessagesStore()
    await store.openConversation(1)

    await store.send('hello')
    expect(store.messages).toEqual([saved])
    vi.mocked(messageApi.messages).mockResolvedValue([saved])
    await store.openConversation(1)
    expect(store.messages).toEqual([saved])
  })

  it('retains a confirmed send when switching away before the response', async () => {
    const pending = deferred<Message>()
    const saved = message(7, 1)
    vi.mocked(messageApi.send).mockReturnValueOnce(pending.promise)
    vi.mocked(messageApi.messages).mockResolvedValue([])
    const store = useMessagesStore()
    await store.openConversation(1)

    const sending = store.send('hello')
    await store.openConversation(2)
    pending.resolve(saved)
    await sending
    expect(store.messages).toEqual([])
    await store.openConversation(1)
    expect(store.messages).toEqual([saved])
  })

  it('removes the pending message when sending fails', async () => {
    vi.mocked(messageApi.send).mockRejectedValueOnce(new Error('send failed'))
    vi.mocked(messageApi.messages).mockResolvedValue([])
    const store = useMessagesStore()
    await store.openConversation(1)

    await expect(store.send('hello')).rejects.toThrow('send failed')

    expect(store.messages).toEqual([])
    expect(store.sending).toBe(false)
  })

  it('keeps simultaneous pending messages distinct', async () => {
    const first = deferred<Message>()
    const second = deferred<Message>()
    vi.mocked(messageApi.send).mockReturnValueOnce(first.promise).mockReturnValueOnce(second.promise)
    vi.mocked(messageApi.messages).mockResolvedValue([])
    const store = useMessagesStore()
    await store.openConversation(1)

    const sendFirst = store.send('one')
    const sendSecond = store.send('two')
    expect(new Set(store.messages.map((item) => item.id)).size).toBe(2)
    first.resolve(message(1, 1))
    await sendFirst
    expect(store.sending).toBe(true)
    expect(store.messages.some((item) => item.content === 'two')).toBe(true)
    second.resolve(message(2, 1))
    await sendSecond
    expect(store.sending).toBe(false)
    expect(store.messages.map((item) => item.id)).toEqual([1, 2])
  })
})

describe('message event stream', () => {
  it('rejects HTML responses and retries with capped exponential backoff', async () => {
    const fetchMock = vi.fn(async () => new Response('<html></html>', {
      status: 200,
      headers: { 'Content-Type': 'text/html' },
    }))
    vi.stubGlobal('fetch', fetchMock)
    const store = useMessagesStore()

    store.connect()
    await vi.advanceTimersByTimeAsync(0)
    expect(store.streamStatus).toBe('reconnecting')
    expect(fetchMock).toHaveBeenCalledTimes(1)

    await vi.advanceTimersByTimeAsync(999)
    expect(fetchMock).toHaveBeenCalledTimes(1)
    await vi.advanceTimersByTimeAsync(1)
    expect(fetchMock).toHaveBeenCalledTimes(2)
    await vi.advanceTimersByTimeAsync(1999)
    expect(fetchMock).toHaveBeenCalledTimes(2)
    await vi.advanceTimersByTimeAsync(1)
    expect(fetchMock).toHaveBeenCalledTimes(3)

    await vi.advanceTimersByTimeAsync(4000 + 8000 + 16000 + 30000 + 30000)
    expect(fetchMock).toHaveBeenCalledTimes(8)
    store.disconnect()
    await vi.advanceTimersByTimeAsync(60000)
    expect(fetchMock).toHaveBeenCalledTimes(8)
    expect(store.streamStatus).toBe('idle')
  })

  it('accepts SSE content type and processes a message event', async () => {
    let stream: ReadableStreamDefaultController<Uint8Array> | undefined
    vi.stubGlobal('fetch', vi.fn(async () => new Response(new ReadableStream<Uint8Array>({
      start(controller) { stream = controller },
    }), { headers: { 'Content-Type': 'text/event-stream; charset=utf-8' } })))
    const store = useMessagesStore()

    store.connect()
    await vi.advanceTimersByTimeAsync(0)
    expect(store.streamStatus).toBe('connected')
    stream?.enqueue(new TextEncoder().encode('data: {"type":"new_message","conversationId":4}\n\n'))
    await vi.advanceTimersByTimeAsync(0)
    expect(messageApi.listConversations).toHaveBeenCalledOnce()

    store.disconnect()
    stream?.close()
    await vi.advanceTimersByTimeAsync(0)
    expect(store.streamStatus).toBe('idle')
  })

  it('does not overwrite the current conversation with an old event refresh', async () => {
    let stream: ReadableStreamDefaultController<Uint8Array> | undefined
    vi.stubGlobal('fetch', vi.fn(async () => new Response(new ReadableStream<Uint8Array>({
      start(controller) { stream = controller },
    }), { headers: { 'Content-Type': 'text/event-stream' } })))
    const refresh = deferred<Message[]>()
    vi.mocked(messageApi.messages)
      .mockResolvedValueOnce([message(1, 1)])
      .mockReturnValueOnce(refresh.promise)
      .mockResolvedValueOnce([message(2, 2)])
    const store = useMessagesStore()
    await store.openConversation(1)
    store.connect()
    await vi.advanceTimersByTimeAsync(0)
    stream?.enqueue(new TextEncoder().encode('data: {"type":"new_message","conversationId":1}\n\n'))
    await vi.advanceTimersByTimeAsync(0)

    await store.openConversation(2)
    refresh.resolve([message(3, 1)])
    await vi.advanceTimersByTimeAsync(0)

    expect(store.activeId).toBe(2)
    expect(store.messages).toEqual([message(2, 2)])
    store.disconnect()
    stream?.close()
  })

  it('backs off when streams repeatedly close immediately after their initial comment', async () => {
    const fetchMock = vi.fn(async () => new Response(':connected\n\n', {
      headers: { 'Content-Type': 'text/event-stream' },
    }))
    vi.stubGlobal('fetch', fetchMock)
    const store = useMessagesStore()

    store.connect()
    await vi.advanceTimersByTimeAsync(0)
    expect(store.streamStatus).toBe('reconnecting')
    await vi.advanceTimersByTimeAsync(1000)
    expect(fetchMock).toHaveBeenCalledTimes(2)
    await vi.advanceTimersByTimeAsync(1000)
    expect(fetchMock).toHaveBeenCalledTimes(2)
    await vi.advanceTimersByTimeAsync(1000)
    expect(fetchMock).toHaveBeenCalledTimes(3)
  })

  it('uses incoming heartbeats to detect a stalled stream and reconnect', async () => {
    let stream: ReadableStreamDefaultController<Uint8Array> | undefined
    const fetchMock = vi.fn(async (_url: string, init: RequestInit) => new Response(new ReadableStream<Uint8Array>({
      start(controller) {
        stream = controller
        init.signal?.addEventListener('abort', () => controller.error(new DOMException('Aborted', 'AbortError')))
      },
    }), { headers: { 'Content-Type': 'text/event-stream' } }))
    vi.stubGlobal('fetch', fetchMock)
    const store = useMessagesStore()

    store.connect()
    await vi.advanceTimersByTimeAsync(60000)
    stream?.enqueue(new TextEncoder().encode(':heartbeat\n\n'))
    await vi.advanceTimersByTimeAsync(0)
    await vi.advanceTimersByTimeAsync(74999)
    expect(store.streamStatus).toBe('connected')
    await vi.advanceTimersByTimeAsync(1)
    expect(store.streamStatus).toBe('reconnecting')
    await vi.advanceTimersByTimeAsync(1000)
    expect(fetchMock).toHaveBeenCalledTimes(2)
    expect(store.streamStatus).toBe('connected')
  })

  it('retries when the initial response never arrives', async () => {
    const fetchMock = vi.fn((_url: string, init: RequestInit) => new Promise<Response>((_resolve, reject) => {
      init.signal?.addEventListener('abort', () => reject(new DOMException('Aborted', 'AbortError')))
    }))
    vi.stubGlobal('fetch', fetchMock)
    const store = useMessagesStore()

    store.connect()
    await vi.advanceTimersByTimeAsync(75000)
    expect(store.streamStatus).toBe('reconnecting')
    await vi.advanceTimersByTimeAsync(1000)
    expect(fetchMock).toHaveBeenCalledTimes(2)
  })
})
