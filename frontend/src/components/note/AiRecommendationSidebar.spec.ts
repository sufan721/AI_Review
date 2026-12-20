// @vitest-environment jsdom
import { createApp, defineComponent, h, nextTick } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  aiSuggestions: vi.fn(),
  recommendationFeedback: vi.fn(),
  recommendationPreferenceSummary: vi.fn(),
}))
vi.mock('../../api/note', () => ({ noteApi: mocks }))
vi.mock('../markdown/MarkdownRenderer.vue', () => ({ default: { render: () => null } }))

import AiRecommendationSidebar from './AiRecommendationSidebar.vue'

beforeEach(() => {
  vi.useFakeTimers()
  vi.resetAllMocks()
  mocks.aiSuggestions.mockResolvedValue([{ text: '建议内容', section: null }])
  mocks.recommendationFeedback.mockResolvedValue(undefined)
  mocks.recommendationPreferenceSummary.mockResolvedValue([])
})

afterEach(() => {
  vi.useRealTimers()
})

describe('recommendation feedback', () => {
  it.each([false, true])('records insertion only when the editor accepts it: %s', async (inserted) => {
    const root = document.createElement('div')
    const app = createApp(defineComponent({
      render: () => h(AiRecommendationSidebar, {
        title: '当前标题',
        content: '当前正文',
        noteId: 1,
        onInsertSuggestion: (_suggestion: unknown, complete: (result: boolean) => void) => complete(inserted),
      }),
    }))
    app.mount(root)
    await vi.advanceTimersByTimeAsync(1500)
    await nextTick()
    const button = root.querySelector<HTMLButtonElement>('.ai-item-footer button')
    expect(button).not.toBeNull()
    button!.click()
    await Promise.resolve()
    await nextTick()
    expect(mocks.recommendationFeedback).toHaveBeenCalledTimes(inserted ? 1 : 0)
    expect(mocks.recommendationPreferenceSummary).toHaveBeenCalledTimes(inserted ? 2 : 1)
    app.unmount()
  })
})
