import { afterEach, describe, expect, it, vi } from 'vitest'
import { chatApi } from './chat'
import { setToken } from './request'

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

function mockFetch() {
  const fetchMock = vi.fn().mockImplementation(async () => jsonResponse({ code: 0, message: 'OK', data: null }))
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

afterEach(() => {
  vi.unstubAllGlobals()
  setToken(null)
})

describe('chatApi', () => {
  it('lists sessions with and without keyword', async () => {
    const fetchMock = mockFetch()

    await chatApi.list()
    await chatApi.list('报销')

    expect(fetchMock.mock.calls[0][0]).toBe('/api/chat/sessions')
    expect(fetchMock.mock.calls[1][0]).toBe('/api/chat/sessions?keyword=%E6%8A%A5%E9%94%80')
  })

  it('creates and removes sessions', async () => {
    const fetchMock = mockFetch()

    await chatApi.create()
    await chatApi.remove(7)

    expect(fetchMock.mock.calls[0][0]).toBe('/api/chat/sessions')
    expect(fetchMock.mock.calls[0][1].method).toBe('POST')
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({})
    expect(fetchMock.mock.calls[1][0]).toBe('/api/chat/sessions/7')
    expect(fetchMock.mock.calls[1][1].method).toBe('DELETE')
  })

  it('updates title and scope via PATCH', async () => {
    const fetchMock = mockFetch()

    await chatApi.update(7, { title: '新标题', selectedScope: { knowledgeBaseId: 3 } })

    expect(fetchMock.mock.calls[0][0]).toBe('/api/chat/sessions/7')
    expect(fetchMock.mock.calls[0][1].method).toBe('PATCH')
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({
      title: '新标题',
      selectedScope: { knowledgeBaseId: 3 },
    })
  })

  it('loads message history and citations', async () => {
    const fetchMock = mockFetch()

    await chatApi.messages(7)

    expect(fetchMock.mock.calls[0][0]).toBe('/api/chat/sessions/7/messages')
  })

  it('sends plain chat without any resource scope', async () => {
    const fetchMock = mockFetch()

    await chatApi.ask(7, { question: '你好' })

    expect(fetchMock.mock.calls[0][0]).toBe('/api/chat/sessions/7/messages')
    expect(fetchMock.mock.calls[0][1].method).toBe('POST')
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({ question: '你好' })
  })

  it('lists remote chat models, forces refresh and enhances prompts', async () => {
    const fetchMock = vi.fn()
      .mockImplementationOnce(async () => jsonResponse({
        code: 0, message: 'OK', data: [
          { id: 'deepseek-chat', name: 'deepseek-chat', enabled: true },
          { id: 'deepseek-reasoner', name: 'deepseek-reasoner', enabled: true },
        ],
      }))
      .mockImplementationOnce(async () => jsonResponse({
        code: 0, message: 'OK', data: [],
      }))
      .mockImplementationOnce(async () => jsonResponse({
        code: 0, message: 'OK', data: { enhanced: '改写后的问题' },
      }))
    vi.stubGlobal('fetch', fetchMock)

    const models = await chatApi.models()
    await chatApi.models(true)
    const enhanced = await chatApi.enhancePrompt('原问题', 'deepseek-reasoner')

    expect(models.map((model) => model.id)).toEqual(['deepseek-chat', 'deepseek-reasoner'])
    expect(fetchMock.mock.calls[0][0]).toBe('/api/chat/models')
    expect(fetchMock.mock.calls[1][0]).toBe('/api/chat/models?refresh=true')
    expect(enhanced.enhanced).toBe('改写后的问题')
    expect(fetchMock.mock.calls[2][0]).toBe('/api/chat/enhance-prompt')
    expect(JSON.parse(fetchMock.mock.calls[2][1].body)).toEqual({
      question: '原问题', modelId: 'deepseek-reasoner',
    })
  })

  it('uploads audio as multipart form data without a model selector', async () => {
    const fetchMock = vi.fn().mockImplementation(async () => jsonResponse({
      code: 0, message: 'OK', data: { text: '识别出的文字' },
    }))
    vi.stubGlobal('fetch', fetchMock)
    const audio = new Blob(['fake-audio'], { type: 'audio/webm' })

    const result = await chatApi.transcribe(audio, 'voice.webm')

    expect(result.text).toBe('识别出的文字')
    const [path, init] = fetchMock.mock.calls[0]
    expect(path).toBe('/api/chat/transcribe')
    expect(init.method).toBe('POST')
    expect(init.body).toBeInstanceOf(FormData)
    expect((init.body as FormData).get('file')).not.toBeNull()
    expect((init.body as FormData).get('modelId')).toBeNull()
    // 让浏览器自行生成 multipart boundary，不能手动指定 Content-Type
    expect(init.headers['Content-Type']).toBeUndefined()
  })

  it('sends RAG question with explicit scope to the unified endpoint', async () => {
    const fetchMock = mockFetch()
    const selectedScope = { knowledgeBaseId: 3 }

    await chatApi.ask(7, { question: '报销标准？', selectedScope })

    expect(fetchMock.mock.calls[0][0]).toBe('/api/chat/sessions/7/messages')
    expect(fetchMock.mock.calls[0][1].method).toBe('POST')
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({
      question: '报销标准？',
      selectedScope,
    })
  })

  it('parses streamed user, delta and done events in order', async () => {
    const stream = [
      'event: user\ndata: {"id":1,"role":"user","content":"你好","createdAt":"2026-12-10 20:00:00"}\n\n',
      'event: delta\ndata: "你好"\n\n',
      'event: delta\ndata: "，世界"\n\n',
      'event: done\ndata: {"userMessage":{"id":1,"role":"user","content":"你好","createdAt":"2026-12-10 20:00:00"},"assistantMessage":{"id":2,"role":"assistant","content":"你好，世界","createdAt":"2026-12-10 20:00:01"},"session":{"id":7,"mode":"chat","title":"新会话","createdAt":"","updatedAt":"","firstMessageAt":null,"contextTurns":3,"contextSummary":null}}\n\n',
    ].join('')
    const fetchMock = vi.fn().mockResolvedValue(new Response(stream, {
      status: 200,
      headers: { 'Content-Type': 'text/event-stream' },
    }))
    vi.stubGlobal('fetch', fetchMock)

    const received: string[] = []
    const finished = new Promise<void>((resolve) => {
      chatApi.askStream(7, { question: '你好' }, (event) => {
        received.push(event.type === 'delta' ? `delta:${event.delta}` : event.type)
        if (event.type === 'done' || event.type === 'error') resolve()
      })
    })
    await finished

    expect(fetchMock.mock.calls[0][0]).toBe('/api/chat/sessions/7/messages/stream')
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({ question: '你好' })
    expect(received).toEqual(['user', 'delta:你好', 'delta:，世界', 'done'])
  })
})
