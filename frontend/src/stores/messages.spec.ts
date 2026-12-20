import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { messageApi } from '../api/message'
import { setToken } from '../api/request'
import { useMessagesStore } from './messages'

vi.mock('../api/message', () => ({
  messageApi: {
    listConversations: vi.fn().mockResolvedValue([]),
    messages: vi.fn().mockResolvedValue([]),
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
