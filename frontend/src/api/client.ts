import type { ErrorResponse } from './types'

/**
 * API 오류. 백엔드 공통 에러({code, message, fieldErrors})를 그대로 담는다.
 * status 0 = 서버에 닿지 못함(백엔드 꺼짐, 네트워크).
 */
export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly fieldErrors: ErrorResponse['fieldErrors']

  constructor(status: number, code: string, message: string, fieldErrors: ErrorResponse['fieldErrors'] = []) {
    super(message)
    this.status = status
    this.code = code
    this.fieldErrors = fieldErrors
  }

  /** 서버에 연결할 수 없음(꺼짐·프록시 실패) */
  get unreachable(): boolean {
    return this.status === 0
  }
}

export const UNREACHABLE_MESSAGE = '서버에 연결할 수 없습니다. 백엔드(8080)가 켜져 있는지 확인하세요.'

/** 응답 본문이 백엔드 공통 에러 모양인지 */
function isErrorResponse(body: unknown): body is ErrorResponse {
  return typeof body === 'object' && body !== null && 'code' in body && 'message' in body
}

/**
 * 응답 → 결과 또는 ApiError. fetch를 직접 부르지 않아 단위 테스트하기 쉽다.
 * - 2xx: 본문 JSON (204면 undefined)
 * - 백엔드 공통 에러 모양: 그 코드·메시지·필드 오류
 * - 그 밖(본문 없는 500·502·504 등): 개발 서버 프록시가 백엔드에 못 붙은 경우 → 연결 불가로 본다
 */
export async function toResult<T>(response: Response): Promise<T> {
  const text = await response.text()
  let body: unknown = undefined
  if (text) {
    try {
      body = JSON.parse(text)
    } catch {
      body = undefined
    }
  }
  if (response.ok) {
    return body as T
  }
  if (isErrorResponse(body)) {
    throw new ApiError(response.status, body.code, body.message, body.fieldErrors ?? [])
  }
  throw new ApiError(0, 'UNREACHABLE', UNREACHABLE_MESSAGE)
}

/** API 호출. 요청 본문은 로그로 남기지 않는다(Webhook 주소가 들어 있을 수 있음) */
export async function request<T>(method: string, path: string, body?: unknown): Promise<T> {
  let response: Response
  try {
    response = await fetch(path, {
      method,
      headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
    })
  } catch {
    throw new ApiError(0, 'UNREACHABLE', UNREACHABLE_MESSAGE)
  }
  return toResult<T>(response)
}

/** 오류를 사람이 읽는 한 줄로 */
export function errorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    return error.message
  }
  return '알 수 없는 오류가 발생했습니다.'
}
