import type { Monitor, MonitorRequest, MonitorType } from '../api/types'

/** 수정 화면의 Webhook 선택: 그대로 두기 / 새 주소 / 지우기 */
export type WebhookChoice = 'keep' | 'replace' | 'remove'

/** 입력 칸 값(모두 글자). 숫자 칸도 사용자가 지울 수 있으므로 글자로 들고 있다가 보낼 때 바꾼다 */
export interface MonitorForm {
  name: string
  type: MonitorType
  target: string
  intervalSeconds: string
  timeoutSeconds: string
  expectedStatusMin: string
  expectedStatusMax: string
  webhookChoice: WebhookChoice
  webhookUrl: string
}

export const EMPTY_FORM: MonitorForm = {
  name: '',
  type: 'HTTP',
  target: '',
  intervalSeconds: '60',
  timeoutSeconds: '5',
  expectedStatusMin: '200',
  expectedStatusMax: '299',
  webhookChoice: 'replace',
  webhookUrl: '',
}

/** 수정 화면 첫 값. Webhook은 원문을 받지 않으므로 칸은 비워 두고 "그대로 두기"로 시작한다 */
export function formFromMonitor(monitor: Monitor): MonitorForm {
  return {
    name: monitor.name,
    type: monitor.type,
    target: monitor.target,
    intervalSeconds: String(monitor.intervalSeconds),
    timeoutSeconds: String(monitor.timeoutSeconds),
    expectedStatusMin: String(monitor.expectedStatusMin ?? 200),
    expectedStatusMax: String(monitor.expectedStatusMax ?? 299),
    webhookChoice: 'keep',
    webhookUrl: '',
  }
}

/** "" → null, "60" → 60. 숫자가 아니면 NaN이 서버로 가지 않게 null (서버가 필수 칸이면 "필수 입력입니다.", 아니면 기본값) */
function toNumber(value: string): number | null {
  const trimmed = value.trim()
  if (trimmed === '') return null
  const n = Number(trimmed)
  return Number.isFinite(n) ? n : null
}

/**
 * 입력 칸 → 요청 본문.
 * Webhook 규칙(백엔드 MonitorService.update와 같은 약속):
 * - 등록: 칸이 비었으면 null(알림 없음), 아니면 그 주소
 * - 수정: keep → null(기존 유지), remove → ""(삭제), replace → 새 주소
 * HTTP가 아니면 기대 응답 코드는 보내지 않는다(null).
 */
export function toRequest(form: MonitorForm, mode: 'create' | 'edit'): MonitorRequest {
  const isHttp = form.type === 'HTTP'
  let discordWebhookUrl: string | null
  const url = form.webhookUrl.trim()
  if (mode === 'create') {
    discordWebhookUrl = url === '' ? null : url
  } else if (form.webhookChoice === 'keep') {
    discordWebhookUrl = null
  } else if (form.webhookChoice === 'remove') {
    discordWebhookUrl = ''
  } else {
    discordWebhookUrl = url
  }
  return {
    name: form.name.trim(),
    type: form.type,
    target: form.target.trim(),
    intervalSeconds: toNumber(form.intervalSeconds),
    timeoutSeconds: toNumber(form.timeoutSeconds),
    expectedStatusMin: isHttp ? toNumber(form.expectedStatusMin) : null,
    expectedStatusMax: isHttp ? toNumber(form.expectedStatusMax) : null,
    discordWebhookUrl,
  }
}

/** 수정 화면에서 "새 주소 입력"을 고르고 칸을 비우면 저장 전에 막을 메시지 */
export const EMPTY_NEW_WEBHOOK_MESSAGE = "주소를 입력하거나 '삭제'를 고르세요."

/**
 * 서버에 보내기 전 화면에서만 하는 검사. 나머지 입력 규칙은 서버(fieldErrors)에 맡긴다.
 * - 수정 + "새 주소 입력" + 빈 칸 → 막는다. 그대로 보내면 ""가 가서 서버가 Webhook을 지우기 때문(실수로 알림이 끊김)
 */
export function checkForm(form: MonitorForm, mode: 'create' | 'edit'): Record<string, string> {
  if (mode === 'edit' && form.webhookChoice === 'replace' && form.webhookUrl.trim() === '') {
    return { discordWebhookUrl: EMPTY_NEW_WEBHOOK_MESSAGE }
  }
  return {}
}

/** 서버 fieldErrors 목록 → { 칸 이름: "메시지1 메시지2" }. 같은 칸 오류가 여러 개면 이어 붙인다 */
export function fieldErrorMap(errors: { field: string; message: string }[]): Record<string, string> {
  const map: Record<string, string> = {}
  for (const { field, message } of errors) {
    map[field] = map[field] ? `${map[field]} ${message}` : message
  }
  return map
}

/** 방식별 대상 입력 예시 */
export const TARGET_HINT: Record<MonitorType, string> = {
  HTTP: '예: https://erp.example.com/health 또는 http://10.0.0.11:8080/health',
  TCP: '예: 10.0.0.11:5432 (호스트:포트)',
  PING: '예: 10.0.0.11 또는 erp.example.com (호스트만)',
}
