import { describe, expect, it } from 'vitest'
import type { Monitor } from '../api/types'
import { checkForm, EMPTY_FORM, EMPTY_NEW_WEBHOOK_MESSAGE, fieldErrorMap, formFromMonitor, toRequest, type MonitorForm } from './form'

const URL = 'https://discord.com/api/webhooks/1/abcd'
const base: MonitorForm = { ...EMPTY_FORM, name: ' ERP 1 ', target: ' https://erp.local/health ' }

describe('Webhook 3가지 선택 → 요청 본문', () => {
  it('수정: 변경 안 함 = null(기존 유지)', () => {
    expect(toRequest({ ...base, webhookChoice: 'keep', webhookUrl: URL }, 'edit').discordWebhookUrl).toBeNull()
  })
  it('수정: 삭제 = 빈 문자열', () => {
    expect(toRequest({ ...base, webhookChoice: 'remove', webhookUrl: URL }, 'edit').discordWebhookUrl).toBe('')
  })
  it('수정: 새 주소 = 그 주소(앞뒤 공백 제거)', () => {
    expect(toRequest({ ...base, webhookChoice: 'replace', webhookUrl: ` ${URL} ` }, 'edit').discordWebhookUrl).toBe(URL)
  })
  it('수정: 새 주소를 골랐는데 비우면 저장 전에 막는다(보내면 ""라서 서버가 삭제로 처리하므로)', () => {
    expect(checkForm({ ...base, webhookChoice: 'replace', webhookUrl: '  ' }, 'edit')).toEqual({ discordWebhookUrl: EMPTY_NEW_WEBHOOK_MESSAGE })
    expect(checkForm({ ...base, webhookChoice: 'replace', webhookUrl: URL }, 'edit')).toEqual({})
    expect(checkForm({ ...base, webhookChoice: 'keep' }, 'edit')).toEqual({})
    expect(checkForm({ ...base, webhookChoice: 'remove' }, 'edit')).toEqual({})
  })
  it('등록: Webhook 칸이 비어도 막지 않는다(알림 없음)', () => {
    expect(checkForm({ ...base, webhookUrl: '' }, 'create')).toEqual({})
  })
  it('등록: 비우면 null, 넣으면 주소', () => {
    expect(toRequest({ ...base, webhookUrl: '' }, 'create').discordWebhookUrl).toBeNull()
    expect(toRequest({ ...base, webhookUrl: URL }, 'create').discordWebhookUrl).toBe(URL)
  })
})

describe('입력 칸 → 요청 본문', () => {
  it('숫자 변환, 공백 제거', () => {
    const body = toRequest(base, 'create')
    expect(body).toMatchObject({ name: 'ERP 1', target: 'https://erp.local/health', intervalSeconds: 60, timeoutSeconds: 5, expectedStatusMin: 200, expectedStatusMax: 299 })
  })
  it('빈 칸·숫자 아닌 값은 null(서버가 필수 안내 또는 기본값)', () => {
    const body = toRequest({ ...base, intervalSeconds: '', timeoutSeconds: 'abc' }, 'create')
    expect(body.intervalSeconds).toBeNull()
    expect(body.timeoutSeconds).toBeNull()
  })
  it('HTTP가 아니면 응답 코드는 보내지 않는다', () => {
    const body = toRequest({ ...base, type: 'TCP', target: '10.0.0.1:5432' }, 'create')
    expect(body.expectedStatusMin).toBeNull()
    expect(body.expectedStatusMax).toBeNull()
  })
  it('수정 첫 값은 Webhook 칸이 비어 있고 "변경 안 함"', () => {
    const monitor = { id: 1, name: 'a', type: 'TCP', target: 'h:1', intervalSeconds: 60, timeoutSeconds: 5, expectedStatusMin: null, expectedStatusMax: null,
      hasDiscordWebhook: true, discordWebhookMasked: '****abcd' } as Monitor
    const form = formFromMonitor(monitor)
    expect(form.webhookChoice).toBe('keep')
    expect(form.webhookUrl).toBe('')
    expect(form.expectedStatusMin).toBe('200')
  })
})

describe('서버 fieldErrors → 칸별 메시지', () => {
  it('칸 이름으로 모으고 같은 칸은 이어 붙인다', () => {
    expect(
      fieldErrorMap([
        { field: 'name', message: '필수 입력입니다.' },
        { field: 'timeoutSeconds', message: '30 이하여야 합니다.' },
        { field: 'timeoutSeconds', message: '체크 주기보다 작아야 합니다.' },
      ]),
    ).toEqual({ name: '필수 입력입니다.', timeoutSeconds: '30 이하여야 합니다. 체크 주기보다 작아야 합니다.' })
    expect(fieldErrorMap([])).toEqual({})
  })
})
