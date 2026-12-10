import type { DashboardMonitor, MonitorStatus } from '../api/types'

/** 가동률 → "99.95%". 감시한 시간이 없으면(null) "데이터 없음" */
export function uptimeText(percent: number | null): string {
  return percent === null ? '데이터 없음' : `${percent.toFixed(2)}%`
}

/** 가동률 색: 99.9 이상 좋음, 99 이상 주의, 그 밖 나쁨 */
export function uptimeLevel(percent: number | null): 'good' | 'warn' | 'bad' | 'none' {
  if (percent === null) return 'none'
  if (percent >= 99.9) return 'good'
  if (percent >= 99) return 'warn'
  return 'bad'
}

/** 응답 시간 → "42ms", 1초 넘으면 "1.25초". 없으면 "-" */
export function responseTimeText(ms: number | null): string {
  if (ms === null) return '-'
  return ms < 1000 ? `${ms}ms` : `${(ms / 1000).toFixed(2)}초`
}

/** 화면에 보이는 상태: 정지가 상태보다 앞선다 */
export type DisplayStatus = MonitorStatus | 'PAUSED'

export function displayStatus(status: MonitorStatus, paused: boolean): DisplayStatus {
  return paused ? 'PAUSED' : status
}

export const STATUS_LABEL: Record<DisplayStatus, string> = {
  UP: '정상',
  DOWN: '장애',
  UNKNOWN: '확인 전',
  PAUSED: '정지',
}

/** 대시보드 정렬 순서: 장애 → 확인 전 → 정상 → 정지. 같은 상태끼리는 이름순 */
const ORDER: Record<DisplayStatus, number> = { DOWN: 0, UNKNOWN: 1, UP: 2, PAUSED: 3 }

export function sortForDashboard(monitors: DashboardMonitor[]): DashboardMonitor[] {
  return [...monitors].sort((a, b) => {
    const byStatus = ORDER[displayStatus(a.status, a.paused)] - ORDER[displayStatus(b.status, b.paused)]
    return byStatus !== 0 ? byStatus : a.name.localeCompare(b.name, 'ko')
  })
}
