export type MarkdownSectionResult = {
  content: string
  cursor: number
}

type Heading = {
  text: string
  level: number
  lineIndex: number
}

type ScannedMarkdown = {
  lines: string[]
  headings: Heading[]
  unclosedFenceStart: number | null
}

const FENCE_PATTERN = /^\s{0,3}(`{3,}|~{3,})/
const HEADING_PATTERN = /^\s{0,3}(#{1,6})\s+(.+?)\s*#*\s*$/
const NUMBERED_SECTION_PATTERN = /^(\d{1,2}(?:\.\d{1,2})*)(?:[.、)]\s*|\s+)(.+)$/
const HORIZONTAL_RULE_PATTERN = /^\s{0,3}(?:(?:\*\s*){3,}|(?:-\s*){3,}|(?:_\s*){3,})\s*$/
const LIST_ITEM_PATTERN = /^(\s*)([-*+]|\d+[.)])\s+/
const HEADING_NUMBER_PATTERN = /^\s*\d+(?:\.\d+)*(?:[.、)]\s*|\s+)/

function isHorizontalRule(line: string): boolean {
  return HORIZONTAL_RULE_PATTERN.test(line)
}

/**
 * 小节末尾常有空行 + `---` 这样的分隔线。内容要插在分隔线之前，
 * 否则会看起来像是加到了分隔线另一边；同时避免误判 setext 标题下划线。
 */
function findTrailingSeparatorStart(lines: string[], sectionLine: number, insertLine: number): number {
  let index = insertLine - 1
  while (index > sectionLine && lines[index].trim() === '') index -= 1
  if (index <= sectionLine || !isHorizontalRule(lines[index])) return insertLine
  if (index - 1 > sectionLine && lines[index - 1].trim() !== '') return insertLine

  let separatorStart = index
  index -= 1
  while (index > sectionLine) {
    if (lines[index].trim() === '') {
      index -= 1
      continue
    }
    if (!isHorizontalRule(lines[index])) break
    if (index - 1 > sectionLine && lines[index - 1].trim() !== '') break
    separatorStart = index
    index -= 1
  }
  return separatorStart
}

function scanMarkdown(markdown: string): ScannedMarkdown {
  const lines = markdown.split(/\r?\n/)
  const atxHeadings: Heading[] = []
  const numberedHeadings: Heading[] = []
  let fenceMarker = ''
  let fenceStartLine: number | null = null
  for (let index = 0; index < lines.length; index += 1) {
    const line = lines[index]
    const fence = line.match(FENCE_PATTERN)
    if (fence !== null) {
      const marker = fence[1][0]
      if (fenceMarker === '') {
        fenceMarker = marker
        fenceStartLine = index
      } else if (fenceMarker === marker) {
        fenceMarker = ''
        fenceStartLine = null
      }
      continue
    }
    if (fenceMarker !== '') continue
    const heading = line.match(HEADING_PATTERN)
    if (heading !== null) {
      atxHeadings.push({ text: heading[2].trim(), level: heading[1].length, lineIndex: index })
      continue
    }
    const numbered = line.match(NUMBERED_SECTION_PATTERN)
    if (numbered !== null) {
      numberedHeadings.push({
        text: line.trim(),
        level: numbered[1].split('.').length,
        lineIndex: index,
      })
    }
  }
  // 有些笔记没有 Markdown 标题，而是用「1. 标题 / 2. 标题」写章节（列表式结构）。
  // 没有足够 ATX 标题时，用带编号的顶格行作为小节；有正式标题的笔记不混入列表项。
  const headings =
    atxHeadings.length < 2 && numberedHeadings.length >= 2 ? numberedHeadings : atxHeadings
  return { lines, headings, unclosedFenceStart: fenceStartLine }
}

function normalizeHeading(text: string): string {
  return text.trim().replace(/^#+\s*/, '').replace(/\s+/g, ' ').toLowerCase()
}

/** 当前笔记里可用于 AI 归类的 Markdown 小节标题（自动跳过代码块中的 # 行）。 */
export function extractHeadings(markdown: string): string[] {
  const headings = scanMarkdown(markdown).headings
  const seen = new Set<string>()
  return headings
    .map((heading) => heading.text)
    .filter((text) => {
      const normalized = normalizeHeading(text)
      if (normalized === '' || seen.has(normalized)) return false
      seen.add(normalized)
      return true
    })
}

export function hasUnclosedCodeFence(markdown: string): boolean {
  return scanMarkdown(markdown).unclosedFenceStart !== null
}

function hasHeadingNumber(text: string): boolean {
  return HEADING_NUMBER_PATTERN.test(text)
}

/**
 * 给出一个更适合展示的小节路径。
 * 标题本身带编号就原样返回；没有编号的子标题则带上最近的带编号父级，
 * 例如 “进程与线程” -> “2. 进程管理 › 进程与线程”。
 */
export function sectionPath(markdown: string, section: string): string {
  const headings = scanMarkdown(markdown).headings
  const targetIndex = headings.findIndex((heading) => normalizeHeading(heading.text) === normalizeHeading(section))
  if (targetIndex < 0) return section
  const target = headings[targetIndex]
  if (hasHeadingNumber(target.text)) return target.text

  const chain: Heading[] = [target]
  let currentLevel = target.level
  for (let index = targetIndex - 1; index >= 0; index -= 1) {
    const candidate = headings[index]
    if (candidate.level >= currentLevel) continue
    chain.push(candidate)
    currentLevel = candidate.level
    if (hasHeadingNumber(candidate.text)) {
      return chain.reverse().map((heading) => heading.text).join(' › ')
    }
  }
  return target.text
}

function listPrefixFor(line: string): string | null {
  const match = line.match(LIST_ITEM_PATTERN)
  if (match === null) return null
  const indent = match[1]
  let marker = match[2]
  const ordered = marker.match(/^(\d+)([.)])$/)
  if (ordered !== null) {
    marker = `${Number(ordered[1]) + 1}${ordered[2]}`
  }
  return `${indent}${marker} `
}

/**
 * 把一段内容插到指定小节的末尾；找不到标题或插入点不安全时返回 null。
 * 如果小节最后是列表，就按相同列表样式追加一项，避免用空行把内容与列表隔开；
 * 否则作为新段落插入。
 */
export function insertParagraphIntoSection(
  markdown: string,
  section: string,
  text: string,
): MarkdownSectionResult | null {
  const scanned = scanMarkdown(markdown)

  const target = normalizeHeading(section)
  const targetHeading = scanned.headings.find((heading) => normalizeHeading(heading.text) === target)
  if (targetHeading === undefined) return null

  const nextHeading = scanned.headings.find(
    (heading) => heading.lineIndex > targetHeading.lineIndex && heading.level <= targetHeading.level,
  )
  const rawInsertLineIndex = nextHeading?.lineIndex ?? scanned.lines.length
  // 未闭合代码块之前的小节仍可安全插入；只有插入点落在未闭合代码块之后才拒绝。
  if (scanned.unclosedFenceStart !== null && rawInsertLineIndex > scanned.unclosedFenceStart) return null
  const insertLineIndex = findTrailingSeparatorStart(
    scanned.lines,
    targetHeading.lineIndex,
    rawInsertLineIndex,
  )

  let lastContentLineIndex = insertLineIndex - 1
  while (lastContentLineIndex > targetHeading.lineIndex && scanned.lines[lastContentLineIndex].trim() === '') {
    lastContentLineIndex -= 1
  }
  const listPrefix =
    lastContentLineIndex > targetHeading.lineIndex
      ? listPrefixFor(scanned.lines[lastContentLineIndex])
      : null
  if (listPrefix !== null) {
    const before = scanned.lines.slice(0, lastContentLineIndex + 1)
    const after = scanned.lines.slice(lastContentLineIndex + 1)
    const item = `${listPrefix}${text.replace(/\s*\r?\n\s*/g, ' ').trim()}`
    const merged = [...before, item, ...after]
    return { content: merged.join('\n'), cursor: [...before, item].join('\n').length }
  }

  const before = scanned.lines.slice(0, insertLineIndex)
  const after = scanned.lines.slice(insertLineIndex)
  if (before.length > 0 && before[before.length - 1].trim() !== '') before.push('')
  if (after.length > 0 && after[0].trim() !== '') after.unshift('')

  const blockLines = text.split(/\r?\n/)
  const merged = [...before, ...blockLines, ...after]
  const cursor = [...before, ...blockLines].join('\n').length
  return { content: merged.join('\n'), cursor }
}

/** 没有可定位的小节时追加到整篇笔记末尾，并保证与当前结尾隔开一个空行。 */
export function appendParagraph(markdown: string, text: string): MarkdownSectionResult {
  const endsWithBlankLine = /(?:\r?\n){2}$/.test(markdown)
  const endsWithNewline = /\r?\n$/.test(markdown)
  const separator = markdown.length === 0 ? '' : endsWithBlankLine ? '' : endsWithNewline ? '\n' : '\n\n'
  const content = `${markdown}${separator}${text}\n`
  return { content, cursor: content.length }
}
