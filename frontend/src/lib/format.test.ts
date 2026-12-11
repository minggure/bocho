import { describe, expect, it } from 'vitest'
import type { DashboardMonitor } from '../api/types'
import { connectivityBanner, displayStatus, responseTimeText, sortForDashboard, uptimeLevel, uptimeText } from './format'

describe('가동률 표시', () => {
  it('소수 둘째 자리 %, null은 데이터 없음', () => {
    expect(uptimeText(100)).toBe('100.00%')
    expect(uptimeText(42.1)).toBe('42.10%')
    expect(uptimeText(99.99)).toBe('99.99%')
    expect(uptimeText(null)).toBe('데이터 없음')
  })
  it('색 단계', () => {
    expect(uptimeLevel(99.95)).toBe('good')
    expect(uptimeLevel(99.5)).toBe('warn')
    expect(uptimeLevel(42.1)).toBe('bad')
    expect(uptimeLevel(null)).toBe('none')
  })
})

describe('응답 시간', () => {
  it('ms / 초', () => {
    expect(responseTimeText(42)).toBe('42ms')
    expect(responseTimeText(1250)).toBe('1.25초')
    expect(responseTimeText(null)).toBe('-')
  })
})

describe('대시보드 정렬', () => {
  const m = (id: number, name: string, status: DashboardMonitor['status'], paused = false): DashboardMonitor => ({
    id, name, type: 'HTTP', target: 'x', status, paused, hasDiscordWebhook: false,
    lastCheckedAt: null, lastResponseTimeMs: null, lastCheckSuccess: null, uptime24h: null, ongoingIncidentStartedAt: null,
  })
  it('장애 → 확인 전 → 정상 → 정지, 같은 상태는 이름순', () => {
    const sorted = sortForDashboard([m(1, '나', 'UP'), m(2, '가', 'UP'), m(3, '다', 'DOWN'), m(4, '라', 'DOWN', true), m(5, '마', 'UNKNOWN')])
    expect(sorted.map((x) => x.id)).toEqual([3, 5, 2, 1, 4])
  })
  it('정지가 상태보다 앞선다', () => {
    expect(displayStatus('DOWN', true)).toBe('PAUSED')
    expect(displayStatus('DOWN', false)).toBe('DOWN')
  })
})

describe('끊김 띠', () => {
  const targets = ['1.1.1.1:443', '8.8.8.8:443']

  it('LOST면 한국 시각 HH:mm부터 문구', () => {
    expect(connectivityBanner({ status: 'LOST', since: '2026-12-11T09:12:30+09:00', referenceTargets: targets })).toBe(
      '⚠ Bocho 서버의 네트워크 연결이 끊긴 것 같습니다 (09:12부터). 이 동안은 장애 판정·알림을 보류합니다.',
    )
    // 서버가 UTC로 보내도 한국 시각으로
    expect(connectivityBanner({ status: 'LOST', since: '2026-12-11T00:12:30Z', referenceTargets: targets })).toContain('(09:12부터)')
  })

  it('OK·DISABLED·값 없음이면 띠 없음', () => {
    expect(connectivityBanner({ status: 'OK', since: '2026-12-11T09:12:30+09:00', referenceTargets: targets })).toBeNull()
    expect(connectivityBanner({ status: 'DISABLED', since: null, referenceTargets: [] })).toBeNull()
    expect(connectivityBanner(undefined)).toBeNull()
  })
})
