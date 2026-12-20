// @vitest-environment jsdom
import { createApp, nextTick } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  startRestore: vi.fn(),
  loadAll: vi.fn(),
  cancelPolling: vi.fn(),
}))
vi.mock('vue-router', () => ({ useRoute: () => ({ query: { section: 'persistence' } }) }))
vi.mock('../api/admin', () => ({ adminApi: {}, instanceSettingApi: {} }))
vi.mock('../stores/auth', () => ({ useAuthStore: () => ({ user: null }) }))
vi.mock('../stores/attachmentStorage', () => ({ useAttachmentStorageStore: () => ({}) }))
vi.mock('../components/admin/VoiceModelsPanel.vue', () => ({ default: { render: () => null } }))
vi.mock('../stores/persistence', () => ({
  CRON_OPTIONS: [],
  usePersistenceStore: () => ({
    ...mocks,
    busy: false,
    status: null,
    setting: null,
    task: null,
    total: 1,
    records: [{
      id: 1, fileName: 'snapshot.zip', triggerType: 'MANUAL', status: 'SUCCESS',
      keepForever: false, sizeBytes: 10, rowCount: 1, startedAt: '', errorMessage: null,
    }],
  }),
}))

import AdminView from './AdminView.vue'

beforeEach(() => {
  vi.resetAllMocks()
  mocks.loadAll.mockResolvedValue(undefined)
  mocks.startRestore.mockResolvedValue(undefined)
})

describe('restore confirmation', () => {
  it('warns about retained user-linked data while keeping restore available', async () => {
    const root = document.createElement('div')
    const app = createApp(AdminView)
    app.mount(root)
    await nextTick()
    const restoreButton = [...root.querySelectorAll('button')].find((button) => button.textContent?.trim() === '恢复')
    expect(restoreButton).toBeDefined()
    restoreButton!.click()
    await nextTick()
    const dialog = root.querySelector('[role="dialog"]')!
    expect(dialog.textContent).toContain('聊天')
    expect(dialog.textContent).toContain('用户 ID')
    expect(dialog.textContent).toContain('归属')
    const confirmButton = [...dialog.querySelectorAll('button')]
      .find((button) => button.textContent?.trim() === '确认恢复')!
    expect(confirmButton.disabled).toBe(true)
    const input = dialog.querySelector<HTMLInputElement>('input')!
    input.value = 'RESTORE'
    input.dispatchEvent(new Event('input'))
    await nextTick()
    expect(confirmButton.disabled).toBe(false)
    confirmButton.click()
    await Promise.resolve()
    await nextTick()
    expect(mocks.startRestore).toHaveBeenCalledWith(1)
    app.unmount()
  })
})
