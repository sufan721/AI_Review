// @vitest-environment jsdom
import { createApp, defineComponent, h, nextTick, reactive } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Note } from '../types/note'

const mocks = vi.hoisted(() => ({
  fetchOne: vi.fn(),
  save: vi.fn(),
  replace: vi.fn(),
  push: vi.fn(),
  insertResult: vi.fn(),
}))

vi.mock('../stores/notes', () => ({ useNotesStore: () => mocks }))
vi.mock('vue-router', () => ({
  useRoute: () => ({ query: {} }),
  useRouter: () => ({ replace: mocks.replace, push: mocks.push }),
}))
vi.mock('../components/markdown/MarkdownRenderer.vue', () => ({ default: { render: () => null } }))
vi.mock('../components/note/AiRecommendationSidebar.vue', async () => {
  const { defineComponent, h } = await import('vue')
  return {
    default: defineComponent({
      emits: ['insert-suggestion'],
      setup(_props, { emit }) {
        return () => h('button', {
          class: 'test-insert',
          onClick: () => emit('insert-suggestion', { text: '新增内容', section: null }, mocks.insertResult),
        })
      },
    }),
  }
})

import NoteEditView from './NoteEditView.vue'

const note: Note = {
  id: 1, title: '旧标题', content: '旧正文', isPinned: false, isArchived: false,
  contentVersion: 1, indexStatus: 'PENDING', createdAt: '', updatedAt: '',
}

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason: Error) => void
  const promise = new Promise<T>((res, rej) => { resolve = res; reject = rej })
  return { promise, resolve, reject }
}

async function flush() {
  await Promise.resolve()
  await nextTick()
  await Promise.resolve()
}

function mount(id?: string) {
  const props = reactive<{ id?: string }>({ id })
  const root = document.createElement('div')
  const app = createApp(defineComponent({ render: () => h(NoteEditView, { id: props.id }) }))
  app.mount(root)
  const save = () => root.querySelector<HTMLButtonElement>('.btn-primary')!.click()
  return { props, root, save, unmount: () => app.unmount() }
}

beforeEach(() => {
  vi.resetAllMocks()
  mocks.fetchOne.mockResolvedValue(note)
  mocks.save.mockResolvedValue(note)
})

describe('note editor request safety', () => {
  it('does not save the previous note after loading another note fails', async () => {
    const pending = deferred<Note>()
    mocks.fetchOne.mockResolvedValueOnce(note).mockReturnValueOnce(pending.promise)
    const editor = mount('1')
    await flush()
    editor.props.id = '2'
    await flush()
    expect(editor.root.querySelector<HTMLTextAreaElement>('textarea')?.value).toBe('')
    editor.save()
    expect(mocks.save).not.toHaveBeenCalled()
    pending.reject(new Error('加载失败'))
    await flush()
    editor.save()
    expect(mocks.save).not.toHaveBeenCalled()
    expect(editor.root.querySelector('.form-error')?.textContent).toBe('加载失败')
    editor.unmount()
  })

  it('locks editing while saving so edits cannot be mistaken for saved data', async () => {
    const pending = deferred<Note>()
    mocks.save.mockReturnValueOnce(pending.promise)
    const editor = mount('1')
    await flush()
    editor.save()
    await flush()
    const fields = [...editor.root.querySelectorAll('input, textarea')]
    expect(fields.length).toBe(2)
    expect(fields.every((el) => (el as HTMLInputElement).disabled)).toBe(true)
    editor.save()
    expect(mocks.save).toHaveBeenCalledTimes(1)
    pending.resolve(note)
    await flush()
    expect(fields.every((el) => !(el as HTMLInputElement).disabled)).toBe(true)
    expect(editor.root.textContent).toContain('已保存')
    editor.unmount()
  })

  it('does not redirect to a created note after navigating away during save', async () => {
    const pending = deferred<Note>()
    mocks.save.mockReturnValueOnce(pending.promise)
    const editor = mount()
    editor.save()
    editor.props.id = '2'
    await flush()
    pending.resolve(note)
    await flush()
    expect(mocks.replace).not.toHaveBeenCalled()
    editor.unmount()
  })

  it('does not redirect after the editor is unmounted during creation', async () => {
    const pending = deferred<Note>()
    mocks.save.mockReturnValueOnce(pending.promise)
    const editor = mount()
    editor.save()
    editor.unmount()
    pending.resolve(note)
    await flush()
    expect(mocks.replace).not.toHaveBeenCalled()
  })

  it('keeps the edited content available for retry when saving fails', async () => {
    mocks.save.mockRejectedValueOnce(new Error('保存失败'))
    const editor = mount('1')
    await flush()
    const textarea = editor.root.querySelector<HTMLTextAreaElement>('textarea')!
    textarea.value = '未保存的修改'
    textarea.dispatchEvent(new Event('input'))
    editor.save()
    await flush()
    expect(mocks.save).toHaveBeenCalledWith(1, { title: '旧标题', content: '未保存的修改' })
    expect(textarea.value).toBe('未保存的修改')
    expect(textarea.disabled).toBe(false)
    expect(editor.root.querySelector('.form-error')?.textContent).toBe('保存失败')
    editor.unmount()
  })

  it('does not treat an invalid address as a new note', async () => {
    const editor = mount()
    editor.props.id = 'invalid'
    await flush()
    expect(editor.root.querySelector('.form-error')?.textContent).toBe('笔记地址无效')
    editor.save()
    expect(mocks.save).not.toHaveBeenCalled()
    editor.unmount()
  })

  it('only confirms a recommendation when it was actually inserted', async () => {
    const alert = vi.spyOn(window, 'alert').mockImplementation(() => {})
    const editor = mount('1')
    await flush()
    const textarea = editor.root.querySelector<HTMLTextAreaElement>('textarea')!
    textarea.value = '```js\nunfinished'
    textarea.dispatchEvent(new Event('input'))
    await flush()
    editor.root.querySelector<HTMLButtonElement>('.test-insert')!.click()
    expect(alert).toHaveBeenCalledOnce()
    expect(mocks.insertResult).toHaveBeenLastCalledWith(false)
    expect(textarea.value).toBe('```js\nunfinished')
    textarea.value = '正文'
    textarea.dispatchEvent(new Event('input'))
    await flush()
    editor.root.querySelector<HTMLButtonElement>('.test-insert')!.click()
    expect(mocks.insertResult).toHaveBeenLastCalledWith(true)
    await flush()
    expect(textarea.value).toContain('新增内容')
    editor.unmount()
    alert.mockRestore()
  })
})
