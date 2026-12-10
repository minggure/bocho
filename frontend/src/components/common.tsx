import type { ReactNode } from 'react'
import { ApiError, UNREACHABLE_MESSAGE } from '../api/client'
import { STATUS_LABEL, type DisplayStatus } from '../lib/format'
import { koreanDateTime, relativeTime } from '../lib/time'

/** 상태 색 점 + 글자 (초록 정상, 빨강 장애, 회색 확인 전, 파랑 정지) */
export function StatusBadge({ status }: { status: DisplayStatus }) {
  return <span className={`badge badge-${status.toLowerCase()}`}>{STATUS_LABEL[status]}</span>
}

/** "3분 전" + 마우스를 올리면 정확한 한국 시각 */
export function RelativeTime({ value, now }: { value: string | null; now: number }) {
  return <time title={koreanDateTime(value)}>{relativeTime(value, now)}</time>
}

/**
 * 불러오기 실패 안내. 서버에 못 붙으면 "서버에 연결할 수 없습니다", 그 밖은 서버가 준 메시지.
 * "다시 시도"를 누르면 바로 다시 부른다(자동 새로고침도 계속 시도한다).
 */
export function ErrorPanel({ error, onRetry }: { error: unknown; onRetry: () => void }) {
  const unreachable = !(error instanceof ApiError) || error.unreachable
  return (
    <div className="error-panel" role="alert">
      <strong>{unreachable ? UNREACHABLE_MESSAGE : (error as ApiError).message}</strong>
      {unreachable && <p>백엔드를 켠 뒤 다시 시도하세요. 화면은 자동으로도 다시 시도합니다.</p>}
      <button type="button" onClick={onRetry}>
        다시 시도
      </button>
    </div>
  )
}

/** 이전 / 1 / 3 / 다음 */
export function Pagination({
  page,
  totalPages,
  onChange,
}: {
  page: number
  totalPages: number
  onChange: (page: number) => void
}) {
  if (totalPages <= 1) return null
  return (
    <div className="pagination">
      <button type="button" disabled={page === 0} onClick={() => onChange(page - 1)}>
        이전
      </button>
      <span>
        {page + 1} / {totalPages}
      </span>
      <button type="button" disabled={page + 1 >= totalPages} onClick={() => onChange(page + 1)}>
        다음
      </button>
    </div>
  )
}

/** 제목이 있는 흰 상자 */
export function Section({ title, actions, children }: { title: string; actions?: ReactNode; children: ReactNode }) {
  return (
    <section className="card">
      <div className="card-header">
        <h2>{title}</h2>
        {actions}
      </div>
      {children}
    </section>
  )
}

/** 실패 이유: 한국어를 크게, 오류 원문(자바 예외 이름 등)은 작게 */
export function FailureText({ reasonText, errorMessage }: { reasonText: string | null; errorMessage: string | null }) {
  if (!reasonText && !errorMessage) return <>-</>
  return (
    <span>
      {reasonText ?? '알 수 없음'}
      {errorMessage && <small className="raw-error">{errorMessage}</small>}
    </span>
  )
}
