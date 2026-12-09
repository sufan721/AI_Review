import { describe, expect, it } from 'vitest'
import { formatBeijingTime } from './dateTime'

describe('formatBeijingTime', () => {
  it('returns an empty string for empty time values', () => {
    expect(formatBeijingTime(null)).toBe('')
    expect(formatBeijingTime(undefined)).toBe('')
    expect(formatBeijingTime('   ')).toBe('')
  })

  it('keeps backend bare Beijing datetime without a second timezone conversion', () => {
    expect(formatBeijingTime('2026-12-09 18:43:53')).toBe('2026-12-09 18:43:53')
    expect(formatBeijingTime('2026-12-09T18:43:53.123')).toBe('2026-12-09 18:43:53')
  })

  it('converts an ISO timestamp to Beijing time', () => {
    expect(formatBeijingTime('2026-12-09T10:43:53Z')).toBe('2026-12-09 18:43:53')
    expect(formatBeijingTime('2026-12-09T10:43:53+00:00')).toBe('2026-12-09 18:43:53')
  })

  it('returns the original value when the timestamp cannot be parsed', () => {
    expect(formatBeijingTime('2026-13-40 99:99:99Z')).toBe('2026-13-40 99:99:99Z')
  })
})
