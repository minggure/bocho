import { describe, expect, it } from 'vitest'
import { durationText, elapsedText, koreanDateTime, parseServerTime, relativeTime } from './time'

const NOW = Date.parse('2026-12-10T12:00:00+09:00')

describe('parseServerTime', () => {
  it('오프셋이 있으면 그대로 읽는다', () => {
    expect(parseServerTime('2026-12-10T12:00:00+09:00').getTime()).toBe(NOW)
  })
  it('오프셋이 없으면 한국 시각으로 읽는다(모니터 API)', () => {
    expect(parseServerTime('2026-12-10T12:00:00').getTime()).toBe(NOW)
    expect(parseServerTime('2026-12-10T12:00:00.123456').getTime()).toBe(NOW + 123)
  })
})

describe('relativeTime', () => {
  const ago = (s: number) => new Date(NOW - s * 1000).toISOString()
  it('단위별로 바꾼다', () => {
    expect(relativeTime(ago(2), NOW)).toBe('방금 전')
    expect(relativeTime(ago(42), NOW)).toBe('42초 전')
    expect(relativeTime(ago(60), NOW)).toBe('1분 전')
    expect(relativeTime(ago(3599), NOW)).toBe('59분 전')
    expect(relativeTime(ago(7200), NOW)).toBe('2시간 전')
    expect(relativeTime(ago(3 * 86400), NOW)).toBe('3일 전')
  })
  it('미래(시계 차이)는 방금 전, 값이 없으면 아직 없음', () => {
    expect(relativeTime(ago(-30), NOW)).toBe('방금 전')
    expect(relativeTime(null, NOW)).toBe('아직 없음')
  })
})

describe('durationText / elapsedText', () => {
  it('가장 큰 두 단위만', () => {
    expect(durationText(0)).toBe('0초')
    expect(durationText(45)).toBe('45초')
    expect(durationText(243)).toBe('4분 3초')
    expect(durationText(7500)).toBe('2시간 5분')
    expect(durationText(3 * 86400 + 4 * 3600 + 59)).toBe('3일 4시간')
    expect(durationText(3600)).toBe('1시간')
  })
  it('장애 "N분째"', () => {
    expect(elapsedText('2026-12-10T11:48:00+09:00', NOW)).toBe('12분')
  })
})

describe('koreanDateTime', () => {
  it('한국 시간으로 보여 준다(UTC 입력도)', () => {
    expect(koreanDateTime('2026-12-10T03:00:05Z')).toContain('12:00:05')
    expect(koreanDateTime(null)).toBe('-')
  })
})
