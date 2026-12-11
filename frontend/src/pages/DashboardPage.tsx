import { Link, useNavigate } from 'react-router-dom'
import { getDashboard } from '../api/monitors'
import type { DashboardSummary } from '../api/types'
import { ErrorPanel, RelativeTime, StatusBadge } from '../components/common'
import { useNow } from '../hooks/useNow'
import { usePolling } from '../hooks/usePolling'
import { connectivityBanner, displayStatus, responseTimeText, sortForDashboard, uptimeLevel, uptimeText } from '../lib/format'
import { elapsedText, relativeTime } from '../lib/time'

/** 대시보드 자동 새로고침 주기 (사용자 결정 2026-12-10: 10초) */
export const DASHBOARD_REFRESH_MS = 10_000

/** 대시보드(/): 요약 숫자 + 모니터 표. 10초마다 GET /api/dashboard */
export default function DashboardPage() {
  const { data, error, updatedAt, refresh } = usePolling(getDashboard, DASHBOARD_REFRESH_MS, 'dashboard')
  const now = useNow()
  const navigate = useNavigate()

  if (!data) {
    return error ? <ErrorPanel error={error} onRetry={refresh} /> : <p className="muted">불러오는 중…</p>
  }

  const monitors = sortForDashboard(data.monitors)
  const banner = connectivityBanner(data.connectivity)
  return (
    <>
      {banner && (
        <div className="connectivity-banner" role="alert">
          <strong>{banner}</strong>
          <span>
            기준 대상({data.connectivity.referenceTargets.join(', ')})이 모두 응답하지 않습니다. 이 PC의 랜선·와이파이·공유기를
            확인하세요. 연결이 돌아오면 이 띠는 저절로 사라집니다.
          </span>
        </div>
      )}
      <div className="page-header">
        <h1>대시보드</h1>
        <div className="refresh">
          <span className="muted" title="10초마다 자동으로 새로 고칩니다">
            마지막 갱신: {updatedAt ? relativeTime(new Date(updatedAt).toISOString(), now) : '-'}
          </span>
          <button type="button" onClick={refresh}>
            새로고침
          </button>
        </div>
      </div>
      {error !== undefined && <ErrorPanel error={error} onRetry={refresh} />}

      <SummaryCards summary={data.summary} />

      {monitors.length === 0 ? (
        <div className="card empty">
          아직 모니터가 없습니다. <Link to="/monitors/new">모니터 등록</Link>으로 감시할 서버를 추가하세요.
        </div>
      ) : (
        <div className="card table-wrap">
          <table className="monitor-table">
            <thead>
              <tr>
                <th>상태</th>
                <th>이름</th>
                <th>방식</th>
                <th>대상</th>
                <th>마지막 확인</th>
                <th>응답 시간</th>
                <th>24시간 가동률</th>
                <th>장애</th>
              </tr>
            </thead>
            <tbody>
              {monitors.map((m) => {
                const shown = displayStatus(m.status, m.paused)
                return (
                  <tr
                    key={m.id}
                    className={`row-${shown.toLowerCase()} clickable`}
                    onClick={() => navigate(`/monitors/${m.id}`)}
                  >
                    <td>
                      <StatusBadge status={shown} />
                    </td>
                    <td>
                      <Link to={`/monitors/${m.id}`} onClick={(e) => e.stopPropagation()}>
                        {m.name}
                      </Link>
                    </td>
                    <td>{m.type}</td>
                    <td className="target">{m.target}</td>
                    <td>
                      <RelativeTime value={m.lastCheckedAt} now={now} />
                    </td>
                    <td className={m.lastCheckSuccess === false ? 'text-bad' : ''}>
                      {m.lastCheckSuccess === false ? '실패' : responseTimeText(m.lastResponseTimeMs)}
                    </td>
                    <td className={`uptime-${uptimeLevel(m.uptime24h)}`}>{uptimeText(m.uptime24h)}</td>
                    <td>
                      {m.ongoingIncidentStartedAt ? (
                        <span className="text-bad">{elapsedText(m.ongoingIncidentStartedAt, now)}째 장애</span>
                      ) : (
                        <span className="muted">-</span>
                      )}
                    </td>
                  </tr>
                )
              })}
            </tbody>
          </table>
        </div>
      )}
    </>
  )
}

function SummaryCards({ summary }: { summary: DashboardSummary }) {
  return (
    <div className="summary">
      <Stat label="정상" value={summary.up} tone="good" />
      <Stat label="장애" value={summary.down} tone={summary.down > 0 ? 'bad' : 'plain'} />
      <Stat label="확인 전" value={summary.unknown} tone="plain" />
      <Stat label="정지" value={summary.paused} tone="plain" />
      <Stat label="진행 중 장애" value={summary.openIncidents} tone={summary.openIncidents > 0 ? 'bad' : 'plain'} link="/incidents?open=1" />
      <Stat
        label="보내지 못한 알림"
        value={summary.failedNotifications}
        tone={summary.failedNotifications > 0 ? 'alert' : 'plain'}
        title="디스코드로 끝내 보내지 못한 알림 수(전체 기간). 0이 아니면 Webhook 주소나 인터넷 연결을 확인하세요."
      />
    </div>
  )
}

function Stat({
  label,
  value,
  tone,
  link,
  title,
}: {
  label: string
  value: number
  tone: 'good' | 'bad' | 'alert' | 'plain'
  link?: string
  title?: string
}) {
  const body = (
    <>
      <div className="stat-value">{value}</div>
      <div className="stat-label">{label}</div>
    </>
  )
  return (
    <div className={`stat stat-${tone}`} title={title}>
      {link ? <Link to={link}>{body}</Link> : body}
    </div>
  )
}
