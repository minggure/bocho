import { describe, expect, it } from 'vitest'
import { ApiError, toResult } from './client'

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

describe('응답 → 결과/오류', () => {
  it('2xx는 본문, 204는 undefined', async () => {
    expect(await toResult(json(200, { a: 1 }))).toEqual({ a: 1 })
    expect(await toResult(new Response(null, { status: 204 }))).toBeUndefined()
  })
  it('백엔드 공통 에러는 코드·필드 오류를 담는다', async () => {
    const error = await toResult(json(400, { code: 'INVALID_INPUT', message: '입력값이 올바르지 않습니다.', fieldErrors: [{ field: 'name', message: '필수 입력입니다.' }] })).catch((e: unknown) => e)
    expect(error).toBeInstanceOf(ApiError)
    expect((error as ApiError).code).toBe('INVALID_INPUT')
    expect((error as ApiError).fieldErrors).toHaveLength(1)
    expect((error as ApiError).unreachable).toBe(false)
  })
  it('본문 없는 502·500(프록시가 백엔드에 못 붙음)은 연결 불가', async () => {
    const error = await toResult(new Response('', { status: 502 })).catch((e: unknown) => e)
    expect((error as ApiError).unreachable).toBe(true)
    expect((error as ApiError).message).toContain('서버에 연결할 수 없습니다')
  })
})
