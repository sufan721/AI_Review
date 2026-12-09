import { afterEach, describe, expect, it, vi } from 'vitest'
import { adminApi, instanceSettingApi } from './admin'
import { setToken } from './request'
import type { LogPage } from '../types/admin'

function jsonResponse(body: unknown) {
  return new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } })
}

afterEach(() => {
  vi.unstubAllGlobals()
  setToken(null)
})

describe('admin logs api', () => {
  it('builds the query string with all filters and returns typed data', async () => {
    const page: LogPage = {
      items: [{ timestamp: '2026-11-28 20:10:12.734', level: 'ERROR', traceId: 'abc', logger: 'a.b.C', message: 'boom', raw: 'raw boom' }],
      page: 2, size: 50, total: 1, hasMore: false,
    }
    const fetchMock = vi.fn().mockImplementation(async () => jsonResponse({ code: 0, message: 'OK', data: page }))
    vi.stubGlobal('fetch', fetchMock)

    const result = await adminApi.logs({ page: 2, size: 50, level: 'ERROR', keyword: 'boom', traceId: 'abc' })

    expect(fetchMock.mock.calls[0][0]).toBe('/api/admin/logs?page=2&size=50&level=ERROR&keyword=boom&traceId=abc')
    expect(result.items).toHaveLength(1)
    expect(result.items[0].level).toBe('ERROR')
  })

  it('omits empty filters and the ALL level', async () => {
    const fetchMock = vi.fn().mockImplementation(async () =>
      jsonResponse({ code: 0, message: 'OK', data: { items: [], page: 1, size: 50, total: 0, hasMore: false } }))
    vi.stubGlobal('fetch', fetchMock)

    await adminApi.logs({ page: 1, size: 50, level: 'ALL', keyword: '  ', traceId: '' })

    expect(fetchMock.mock.calls[0][0]).toBe('/api/admin/logs?page=1&size=50')
  })
})

describe('instance TTS test api', () => {
  const model = {
    id: 'cosyvoice2',
    name: 'CosyVoice2',
    baseUrl: 'https://api.siliconflow.cn/v1',
    apiKey: 'sk-secret',
    model: 'FunAudioLLM/CosyVoice2-0.5B',
    voice: 'FunAudioLLM/CosyVoice2-0.5B:alex',
    enabled: true,
  }

  it('posts the possibly unsaved config and returns an audio blob', async () => {
    const fetchMock = vi.fn().mockImplementation(async () => new Response(
      new Blob(['fake-audio'], { type: 'audio/mpeg' }),
      { status: 200, headers: { 'Content-Type': 'audio/mpeg' } },
    ))
    vi.stubGlobal('fetch', fetchMock)

    const audio = await instanceSettingApi.testTts(model)

    expect(fetchMock.mock.calls[0][0]).toBe('/api/instance/settings/tts/test')
    expect(fetchMock.mock.calls[0][1].method).toBe('POST')
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual(model)
    expect(audio.size).toBeGreaterThan(0)
    expect(audio.type).toBe('audio/mpeg')
  })

  it('surfaces the server message when synthesis fails', async () => {
    const fetchMock = vi.fn().mockImplementation(async () => new Response(
      JSON.stringify({ code: 400, message: 'TTS 模型未配置 API Key' }),
      { status: 400, headers: { 'Content-Type': 'application/json' } },
    ))
    vi.stubGlobal('fetch', fetchMock)

    await expect(instanceSettingApi.testTts(model)).rejects.toThrow('TTS 模型未配置 API Key')
  })

  it('rejects a response that is not audio', async () => {
    const fetchMock = vi.fn().mockImplementation(async () => new Response('bad', {
      status: 200,
      headers: { 'Content-Type': 'text/plain' },
    }))
    vi.stubGlobal('fetch', fetchMock)

    await expect(instanceSettingApi.testTts(model)).rejects.toThrow('非音频内容')
  })
})
