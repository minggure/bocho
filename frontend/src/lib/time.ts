// 시각 다루기. 화면은 항상 한국 시간으로 보여 준다(브라우저 시간대와 상관없이).

const KOREA_OFFSET = '+09:00'

/**
 * 서버 시각 문자열 → Date.
 * 조회 API(7단계)는 "+09:00"을 붙여 주고, 모니터 API(2단계)는 오프셋 없이 한국 시각을 준다.
 * 오프셋이 없으면 한국 시각으로 읽는다(그냥 new Date()에 넣으면 브라우저 시간대로 읽혀 틀릴 수 있다).
 */
export function parseServerTime(value: string): Date {
  const hasOffset = /([zZ]|[+-]\d{2}:\d{2})$/.test(value)
  return new Date(hasOffset ? value : value + KOREA_OFFSET)
}

/** 초 → "3초 전", "5분 전", "2시간 전", "3일 전". 미래(시계 차이)는 "방금 전" */
export function relativeTime(value: string | null, now: number): string {
  if (!value) {
    return '아직 없음'
  }
  const seconds = Math.floor((now - parseServerTime(value).getTime()) / 1000)
  if (seconds < 5) {
    return '방금 전'
  }
  if (seconds < 60) {
    return `${seconds}초 전`
  }
  if (seconds < 3600) {
    return `${Math.floor(seconds / 60)}분 전`
  }
  if (seconds < 86400) {
    return `${Math.floor(seconds / 3600)}시간 전`
  }
  return `${Math.floor(seconds / 86400)}일 전`
}

/** 지금까지 걸린 시간 → "45초", "12분", "2시간 5분", "3일 4시간" (장애 "N분째"용) */
export function elapsedText(from: string, now: number): string {
  const seconds = Math.max(0, Math.floor((now - parseServerTime(from).getTime()) / 1000))
  return durationText(seconds)
}

/** 초 → 가장 큰 두 단위 ("2시간 5분"). 0초면 "0초" */
export function durationText(totalSeconds: number): string {
  const d = Math.floor(totalSeconds / 86400)
  const h = Math.floor((totalSeconds % 86400) / 3600)
  const m = Math.floor((totalSeconds % 3600) / 60)
  const s = totalSeconds % 60
  const parts: string[] = []
  if (d > 0) parts.push(`${d}일`)
  if (h > 0) parts.push(`${h}시간`)
  if (m > 0) parts.push(`${m}분`)
  if (s > 0 || parts.length === 0) parts.push(`${s}초`)
  return parts.slice(0, 2).join(' ')
}

const KOREAN_DATE_TIME = new Intl.DateTimeFormat('ko-KR', {
  timeZone: 'Asia/Seoul',
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
  hour12: false,
})

/** 정확한 한국 시각 "2026. 12. 10. 14:03:21" (마우스를 올리면 보이는 값) */
export function koreanDateTime(value: string | null): string {
  return value ? KOREAN_DATE_TIME.format(parseServerTime(value)) : '-'
}

const KOREAN_SHORT = new Intl.DateTimeFormat('ko-KR', {
  timeZone: 'Asia/Seoul',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  hour12: false,
})

/** 그래프 가로축용 짧은 시각 "12. 10. 14:05" */
export function koreanShort(value: string): string {
  return KOREAN_SHORT.format(parseServerTime(value))
}

const KOREAN_HOUR_MINUTE = new Intl.DateTimeFormat('ko-KR', {
  timeZone: 'Asia/Seoul',
  hour: '2-digit',
  minute: '2-digit',
  hour12: false,
})

/** 한국 시각 "14:05" (끊김 띠의 "몇 시부터") */
export function koreanHourMinute(value: string): string {
  return KOREAN_HOUR_MINUTE.format(parseServerTime(value))
}
