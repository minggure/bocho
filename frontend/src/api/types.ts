// 백엔드 DTO와 같은 모양의 타입 모음 (백엔드 클래스 이름을 주석에 적었다).
// 백엔드 응답이 바뀌면 이 파일만 고치면 되고, 고치지 않은 곳은 타입 검사(npm run build)에서 빨간 줄이 뜬다.

export type MonitorType = 'HTTP' | 'TCP' | 'PING'
export type MonitorStatus = 'UP' | 'DOWN' | 'UNKNOWN'

/** 공통 에러 응답 — common/error/ErrorResponse.java */
export interface ErrorResponse {
  code: string
  message: string
  fieldErrors: { field: string; message: string }[]
}

/** 페이지 응답 — common/web/PageResponse.java */
export interface PageResponse<T> {
  content: T[]
  page: number
  size: number
  totalElements: number
  totalPages: number
}

/**
 * 모니터 — monitor/dto/MonitorResponse.java.
 * 시각은 오프셋 없는 한국 시각 문자열(예: "2026-12-10T10:47:02.839943")이다. lib/time.ts의 parseServerTime이 +09:00으로 읽는다.
 * Webhook은 원문이 오지 않는다: 등록 여부와 가린 값(끝 4자리)만.
 */
export interface Monitor {
  id: number
  name: string
  type: MonitorType
  target: string
  intervalSeconds: number
  timeoutSeconds: number
  expectedStatusMin: number | null
  expectedStatusMax: number | null
  hasDiscordWebhook: boolean
  discordWebhookMasked: string | null
  enabled: boolean
  status: MonitorStatus
  lastCheckedAt: string | null
  statusChangedAt: string | null
  createdAt: string
  updatedAt: string
}

/**
 * 등록·수정 요청 — monitor/dto/MonitorRequest.java.
 * discordWebhookUrl: 등록 때 null = 알림 없음. 수정 때 null = 기존 값 유지, "" = 삭제, 주소 = 바꾸기.
 */
export interface MonitorRequest {
  name: string
  type: MonitorType
  target: string
  intervalSeconds: number | null
  timeoutSeconds: number | null
  expectedStatusMin: number | null
  expectedStatusMax: number | null
  discordWebhookUrl: string | null
}

/** 대시보드 — query/dto/DashboardResponse.java (시각은 +09:00) */
export interface DashboardSummary {
  total: number
  up: number
  down: number
  unknown: number
  paused: number
  openIncidents: number
  failedNotifications: number
}

export interface DashboardMonitor {
  id: number
  name: string
  type: MonitorType
  target: string
  status: MonitorStatus
  paused: boolean
  hasDiscordWebhook: boolean
  lastCheckedAt: string | null
  lastResponseTimeMs: number | null
  lastCheckSuccess: boolean | null
  uptime24h: number | null
  ongoingIncidentStartedAt: string | null
}

/** Bocho 서버 쪽 네트워크 상태(끊김 감지). LOST면 이 동안 실패를 장애로 세지 않고 알림을 보류한다 */
export type ConnectivityStatus = 'OK' | 'LOST' | 'DISABLED'

export interface Connectivity {
  status: ConnectivityStatus
  /** 이 상태가 된 시각 (LOST면 끊김 시작). DISABLED면 null */
  since: string | null
  /** 기준 대상 (TCP host:port, PING host) */
  referenceTargets: string[]
}

export interface Dashboard {
  generatedAt: string
  summary: DashboardSummary
  monitors: DashboardMonitor[]
  connectivity: Connectivity
}

/** 가동률 — query/dto/UptimeResponse.java */
export type RangeLabel = '24h' | '7d' | '30d'

export interface UptimePeriod {
  range: RangeLabel
  from: string
  to: string
  uptimePercent: number | null
  monitoredSeconds: number
  downtimeSeconds: number
  pausedSeconds: number
  incidentCount: number
}

export interface Uptime {
  monitorId: number
  calculatedAt: string
  periods: UptimePeriod[]
}

/** 확인 기록 — query/dto/CheckResultResponse.java */
export interface CheckResult {
  id: number
  checkedAt: string
  success: boolean
  statusCode: number | null
  responseTimeMs: number
  failureReason: string | null
  failureReasonText: string | null
  errorMessage: string | null
}

/** 응답 시간 그래프 — query/dto/ResponseTimesResponse.java */
export interface ResponseTimeBucket {
  start: string
  avgResponseTimeMs: number | null
  maxResponseTimeMs: number | null
  checks: number
  failures: number
}

export interface ResponseTimes {
  monitorId: number
  range: RangeLabel
  bucketMinutes: number
  from: string
  to: string
  buckets: ResponseTimeBucket[]
}

/** 장애 — query/dto/IncidentResponse.java */
export interface Incident {
  id: number
  monitorId: number
  monitorName: string
  startedAt: string
  endedAt: string | null
  ongoing: boolean
  durationSeconds: number
  durationText: string
  failureReason: string | null
  failureReasonText: string | null
  errorMessage: string | null
}

/** 테스트 알림 — notifier/TestNotificationResponse.java */
export interface TestNotificationResult {
  status: string
  discordStatus: number | null
}
