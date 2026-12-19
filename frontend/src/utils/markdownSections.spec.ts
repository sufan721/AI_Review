import { describe, expect, it } from 'vitest'
import { appendParagraph, extractHeadings, hasUnclosedCodeFence, insertParagraphIntoSection, sectionPath } from './markdownSections'

describe('markdownSections', () => {
  it('uses plain numbered section lines when the note has no Markdown headings', () => {
    const markdown = [
      '云计算导论 · 知识笔记',
      '1. 什么是云计算',
      '正文',
      '- 列表',
      '2. 服务模型',
      '      模型',
      '      服务商',
      '3. 部署模型',
      '正文',
    ].join('\n')
    expect(extractHeadings(markdown)).toEqual(['1. 什么是云计算', '2. 服务模型', '3. 部署模型'])
    expect(sectionPath(markdown, '2. 服务模型')).toBe('2. 服务模型')
  })

  it('does not treat numbered list items as sections when Markdown headings exist', () => {
    const markdown = ['# 总览', '## 1. 常考计算', '1. 第一题', '2. 第二题'].join('\n')
    expect(extractHeadings(markdown)).toEqual(['总览', '1. 常考计算'])
  })

  it('inserts into a numbered section before the next numbered section', () => {
    const markdown = [
      '1. 什么是云计算',
      '正文',
      '- 列表',
      '2. 服务模型',
      '      模型',
      '      服务商',
      '3. 部署模型',
      '正文',
    ].join('\n')
    const listResult = insertParagraphIntoSection(markdown, '1. 什么是云计算', '新增列表项')
    expect(listResult?.content).toBe(
      [
        '1. 什么是云计算',
        '正文',
        '- 列表',
        '- 新增列表项',
        '2. 服务模型',
        '      模型',
        '      服务商',
        '3. 部署模型',
        '正文',
      ].join('\n'),
    )
    const paragraphResult = insertParagraphIntoSection(markdown, '2. 服务模型', '新增段落')
    expect(paragraphResult?.content).toBe(
      [
        '1. 什么是云计算',
        '正文',
        '- 列表',
        '2. 服务模型',
        '      模型',
        '      服务商',
        '',
        '新增段落',
        '',
        '3. 部署模型',
        '正文',
      ].join('\n'),
    )
  })

  it('extracts headings and ignores fenced code blocks', () => {
    const markdown = [
      '# 总览',
      '正文',
      '```md',
      '## 代码示例里的假标题',
      '```',
      '## 4. 支持向量机',
      '### 4.1 核函数',
    ].join('\n')
    expect(extractHeadings(markdown)).toEqual(['总览', '4. 支持向量机', '4.1 核函数'])
  })

  it('inserts a paragraph at the end of the matched section', () => {
    const markdown = ['## 4. 支持向量机', '已有内容', '', '## 5. 聚类', '聚类内容'].join('\n')
    const result = insertParagraphIntoSection(markdown, '4. 支持向量机', '补充内容')
    expect(result?.content).toBe(
      ['## 4. 支持向量机', '已有内容', '', '补充内容', '', '## 5. 聚类', '聚类内容'].join('\n'),
    )
    expect(result?.content).toContain('已有内容')
    expect(result?.cursor).toBe((result?.content.indexOf('补充内容') ?? -1) + '补充内容'.length)
  })

  it('appends a list item before a trailing horizontal rule instead of below it', () => {
    const markdown = [
      '### 2.4 校验码',
      '- 奇偶校验：只能检测奇数个错误，无法纠错',
      '- 海明校验：可检错、纠错',
      '- CRC 循环冗余校验：检错能力强',
      '',
      '---',
      '',
      '## 3. 存储系统',
      '### 3.1 存储器分类',
    ].join('\n')
    const result = insertParagraphIntoSection(markdown, '2.4 校验码', '新增段落')
    expect(result?.content).toBe(
      [
        '### 2.4 校验码',
        '- 奇偶校验：只能检测奇数个错误，无法纠错',
        '- 海明校验：可检错、纠错',
        '- CRC 循环冗余校验：检错能力强',
        '- 新增段落',
        '',
        '---',
        '',
        '## 3. 存储系统',
        '### 3.1 存储器分类',
      ].join('\n'),
    )
  })

  it('inserts a paragraph before a trailing horizontal rule when the section ends with prose', () => {
    const markdown = ['## A', '一段正文', '', '---', '', '## B'].join('\n')
    const result = insertParagraphIntoSection(markdown, 'A', '新增段落')
    expect(result?.content).toBe(['## A', '一段正文', '', '新增段落', '', '---', '', '## B'].join('\n'))
  })

  it('keeps the existing list marker style', () => {
    const markdown = ['## A', '* 已有项目'].join('\n')
    const result = insertParagraphIntoSection(markdown, 'A', '补充项目')
    expect(result?.content).toBe(['## A', '* 已有项目', '* 补充项目'].join('\n'))
  })

  it('does not move above a setext-style underline', () => {
    const markdown = ['## A', '标题下一行', '---', '', '## B'].join('\n')
    const result = insertParagraphIntoSection(markdown, 'A', '新增段落')
    expect((result?.content.indexOf('新增段落') ?? -1) > (result?.content.indexOf('---') ?? -1)).toBe(true)
  })

  it('returns null when the target heading is missing or the insertion point is in an unclosed fence', () => {
    expect(insertParagraphIntoSection('## A', 'B', '补充')).toBeNull()
    expect(insertParagraphIntoSection('## A\n```js\nconst a = 1', 'A', '补充')).toBeNull()
  })

  it('still inserts safely into a section before a later unclosed code fence', () => {
    const markdown = [
      '## 7. 过拟合与欠拟合',
      '已有内容',
      '',
      '## 8. 神经网络基础',
      '```python',
      'print(1)',
    ].join('\n')
    const safe = insertParagraphIntoSection(markdown, '7. 过拟合与欠拟合', '补充内容')
    expect(safe).not.toBeNull()
    expect(safe?.content).toContain('补充内容')
    expect((safe?.content.indexOf('补充内容') ?? -1) < (safe?.content.indexOf('## 8. 神经网络基础') ?? -1)).toBe(true)
    expect(insertParagraphIntoSection(markdown, '8. 神经网络基础', '无法安全插入')).toBeNull()
  })

  it('detects a closed vs unclosed code fence', () => {
    expect(hasUnclosedCodeFence('```js\nconst a = 1\n```')).toBe(false)
    expect(hasUnclosedCodeFence('```js\nconst a = 1')).toBe(true)
  })

  it('shows the parent path for an unnumbered subsection', () => {
    const markdown = [
      '# 操作系统知识库',
      '## 1. 操作系统概述',
      '## 2. 进程管理',
      '### 进程与线程',
      '## 3. 内存管理',
      '### 内存分配',
    ].join('\n')
    expect(sectionPath(markdown, '1. 操作系统概述')).toBe('1. 操作系统概述')
    expect(sectionPath(markdown, '进程与线程')).toBe('2. 进程管理 › 进程与线程')
    expect(sectionPath(markdown, '内存分配')).toBe('3. 内存管理 › 内存分配')
    expect(sectionPath(markdown, '目录')).toBe('目录')
  })

  it('includes intermediate headings when the numbered ancestor is higher up', () => {
    const markdown = ['## 1. 系统', '### 基础', '#### 调度'].join('\n')
    expect(sectionPath(markdown, '调度')).toBe('1. 系统 › 基础 › 调度')
  })

  it('appends with a blank separator', () => {
    expect(appendParagraph('已有内容', '补充内容')).toEqual({
      content: '已有内容\n\n补充内容\n',
      cursor: '已有内容\n\n补充内容\n'.length,
    })
  })
})
