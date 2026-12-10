import { lazy, Suspense, useRef, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { ApiError, errorMessage } from '../api/client'
import {
  deleteMonitor,
  getChecks,
  getMonitor,
  getMonitorIncidents,
  getResponseTimes,
  getUptime,
  pauseMonitor,
  resumeMonitor,
  sendTestNotification,
} from '../api/monitors'
import type { RangeLabel } from '../api/types'
import { ErrorPanel, FailureText, Pagination, RelativeTime, Section, StatusBadge } from '../components/common'
import { useToast } from '../components/Toast'
import { useNow } from '../hooks/useNow'
import { usePolling } from '../hooks/usePolling'
import { displayStatus, responseTimeText, uptimeLevel, uptimeText } from '../lib/format'
import { durationText, koreanDateTime } from '../lib/time'

/** 그래프 라이브러리(Recharts)는 크므로 상세 화면에서 처음 필요할 때 따로 받는다(대시보드는 가볍게) */
const ResponseTimeChart = lazy(() => import('../components/ResponseTimeChart'))

/** 상세 화면 자동 새로고침: 모니터 상태 15초, 나머지 30초, 그래프 60초 */
const MONITOR_REFRESH_MS = 15_000
const HISTORY_REFRESH_MS = 30_000
const CHART_REFRESH_MS = 60_000

const RANGES: { value: RangeLabel; label: string }[] = [
  { value: '24h', label: '24시간' },
  { value: '7d', label: '7일' },
  { value: '30d', label: '30일' },
]

/** 테스트 알림 실패 이유를 한국어로 */
function testNotificationError(error: unknown): string {
  if (error instanceof ApiError && error.code === 'NO_WEBHOOK') {
    return '이 모니터에는 디스코드 Webhook이 없습니다. 수정 화면에서 주소를 넣으세요.'
  }
  if (error instanceof ApiError && error.code === 'DISCORD_FAILED') {
    // 서버 메시지에 디스코드 응답 코드와 확인할 점이 이미 들어 있다
    return `디스코드가 받지 않았습니다: ${error.message}`
  }
  return errorMessage(error)
}

/** 모니터 상세(/monitors/:id) */
export default function MonitorDetailPage() {
  const id = Number(useParams().id)
  const navigate = useNavigate()
  const toast = useToast()
  const now = useNow()
  const [range, setRange] = useState<RangeLabel>('24h')
  const [incidentPage, setIncidentPage] = useState(0)
  const [checkPage, setCheckPage] = useState(0)
  const [failuresOnly, setFailuresOnly] = useState(false)
  /** 처리 중인 버튼. 처리 중에는 모든 버튼을 막아 같은 요청이 두 번 가지 않게 */
  const [busy, setBusy] = useState<string | null>(null)
  /** 화면이 다시 그려지기 전에 두 번 눌려도 막기 위한 즉시 표시(state는 다음 그리기 때 반영되므로) */
  const busyRef = useRef(false)

  const monitor = usePolling(() => getMonitor(id), MONITOR_REFRESH_MS, `monitor-${id}`)
  const uptime = usePolling(() => getUptime(id), HISTORY_REFRESH_MS, `uptime-${id}`)
  const chart = usePolling(() => getResponseTimes(id, range), CHART_REFRESH_MS, `chart-${id}-${range}`)
  const incidents = usePolling(() => getMonitorIncidents(id, incidentPage), HISTORY_REFRESH_MS, `incidents-${id}-${incidentPage}`)
  const checks = usePolling(() => getChecks(id, checkPage, failuresOnly), HISTORY_REFRESH_MS, `checks-${id}-${checkPage}-${failuresOnly}`)

  /** "다시 시도": 다섯 칸을 한 번에 다시 부른다(서버가 다시 켜졌을 때 칸마다 누르지 않게) */
  const retryAll = () => {
    monitor.refresh()
    uptime.refresh()
    chart.refresh()
    incidents.refresh()
    checks.refresh()
  }

  const m = monitor.data
  if (!m) {
    if (monitor.error instanceof ApiError && monitor.error.code === 'MONITOR_NOT_FOUND') {
      return (
        <div className="card empty">
          모니터를 찾을 수 없습니다(삭제되었을 수 있습니다). <Link to="/">대시보드로</Link>
        </div>
      )
    }
    return monitor.error ? <ErrorPanel error={monitor.error} onRetry={retryAll} /> : <p className="muted">불러오는 중…</p>
  }

  /** 버튼 동작 공통: 처리 중 표시 → 실행 → 성공/실패 알림 */
  const run = async (name: string, action: () => Promise<void>) => {
    if (busyRef.current) return
    busyRef.current = true
    setBusy(name)
    try {
      await action()
    } finally {
      busyRef.current = false
      setBusy(null)
    }
  }

  const togglePause = () =>
    run('pause', async () => {
      try {
        if (m.enabled) {
          await pauseMonitor(id)
          toast('정지했습니다. 정지한 시간은 가동률 계산에서 빠집니다.')
        } else {
          await resumeMonitor(id)
          toast('재개했습니다. 곧 바로 확인을 시작합니다.')
        }
        monitor.refresh()
        uptime.refresh()
      } catch (error) {
        toast(errorMessage(error), 'error')
      }
    })

  const remove = () => {
    if (!window.confirm(`"${m.name}" 모니터를 삭제할까요?\n확인 기록과 장애 이력도 함께 지워지고 되돌릴 수 없습니다.`)) return
    void run('delete', async () => {
      try {
        await deleteMonitor(id)
        toast(`"${m.name}" 모니터를 삭제했습니다.`)
        navigate('/')
      } catch (error) {
        toast(errorMessage(error), 'error')
      }
    })
  }

  const testNotify = () =>
    run('test', async () => {
      try {
        await sendTestNotification(id)
        toast('테스트 알림을 보냈습니다. 디스코드 채널을 확인하세요.')
      } catch (error) {
        toast(testNotificationError(error), 'error')
      }
    })

  const shown = displayStatus(m.status, !m.enabled)
  return (
    <>
      <div className="page-header">
        <div>
          <Link to="/" className="muted">
            ← 대시보드
          </Link>
          <h1>
            <StatusBadge status={shown} /> {m.name}
          </h1>
        </div>
        <div className="actions">
          <Link className="button" to={`/monitors/${id}/edit`}>
            수정
          </Link>
          <button type="button" disabled={busy !== null} onClick={togglePause}>
            {busy === 'pause' ? '처리 중…' : m.enabled ? '정지' : '재개'}
          </button>
          <button type="button" disabled={busy !== null} onClick={testNotify}>
            {busy === 'test' ? '보내는 중…' : '테스트 알림'}
          </button>
          <button type="button" className="danger" disabled={busy !== null} onClick={remove}>
            {busy === 'delete' ? '삭제 중…' : '삭제'}
          </button>
        </div>
      </div>

      <div className="grid-2">
        <Section title="설정">
          <dl className="settings">
            <dt>방식</dt>
            <dd>{m.type}</dd>
            <dt>대상</dt>
            <dd className="target">{m.target}</dd>
            <dt>확인 주기 / 제한 시간</dt>
            <dd>
              {m.intervalSeconds}초 / {m.timeoutSeconds}초
            </dd>
            {m.type === 'HTTP' && (
              <>
                <dt>정상 응답 코드</dt>
                <dd>
                  {m.expectedStatusMin} ~ {m.expectedStatusMax}
                </dd>
              </>
            )}
            <dt>디스코드 Webhook</dt>
            <dd>{m.hasDiscordWebhook ? <code>{m.discordWebhookMasked}</code> : <span className="muted">없음 (알림 안 보냄)</span>}</dd>
            <dt>마지막 확인</dt>
            <dd>
              <RelativeTime value={m.lastCheckedAt} now={now} />
            </dd>
            <dt>상태가 바뀐 시각</dt>
            <dd>{koreanDateTime(m.statusChangedAt)}</dd>
          </dl>
        </Section>

        <Section title="가동률">
          {uptime.data ? (
            <div className="uptime-grid">
              {uptime.data.periods.map((p) => (
                <div key={p.range} className="uptime-box" title={`감시 ${durationText(p.monitoredSeconds)}, 정지 ${durationText(p.pausedSeconds)}`}>
                  <div className="muted">{RANGES.find((r) => r.value === p.range)?.label}</div>
                  <div className={`uptime-value uptime-${uptimeLevel(p.uptimePercent)}`}>{uptimeText(p.uptimePercent)}</div>
                  <div className="muted small">
                    장애 {p.incidentCount}번 · {durationText(p.downtimeSeconds)}
                  </div>
                </div>
              ))}
            </div>
          ) : uptime.error ? (
            <ErrorPanel error={uptime.error} onRetry={retryAll} />
          ) : (
            <p className="muted">불러오는 중…</p>
          )}
          <p className="muted small">정지한 시간은 가동률 계산에서 빠집니다.</p>
        </Section>
      </div>

      <Section
        title="응답 시간"
        actions={
          <div className="tabs">
            {RANGES.map((r) => (
              <button key={r.value} type="button" className={range === r.value ? 'active' : ''} onClick={() => setRange(r.value)}>
                {r.label}
              </button>
            ))}
          </div>
        }
      >
        {chart.data && chart.data.range === range ? (
          <Suspense fallback={<p className="muted chart-empty">그래프 준비 중…</p>}>
            <ResponseTimeChart data={chart.data} />
          </Suspense>
        ) : chart.error ? (
          <ErrorPanel error={chart.error} onRetry={retryAll} />
        ) : (
          <p className="muted chart-empty">불러오는 중…</p>
        )}
      </Section>

      <Section title="장애 이력">
        {incidents.data ? (
          incidents.data.totalElements === 0 ? (
            <p className="muted">장애가 없었습니다.</p>
          ) : (
            <>
              <div className="scroll-x">
                <table>
                  <thead>
                    <tr>
                      <th>시작</th>
                      <th>끝</th>
                      <th>지속 시간</th>
                      <th>이유</th>
                    </tr>
                  </thead>
                  <tbody>
                    {incidents.data.content.map((i) => (
                      <tr key={i.id} className={i.ongoing ? 'row-down' : ''}>
                        <td>{koreanDateTime(i.startedAt)}</td>
                        <td>{i.ongoing ? <span className="text-bad">진행 중</span> : koreanDateTime(i.endedAt)}</td>
                        <td>{i.durationText}</td>
                        <td>
                          <FailureText reasonText={i.failureReasonText} errorMessage={i.errorMessage} />
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
              <Pagination page={incidentPage} totalPages={incidents.data.totalPages} onChange={setIncidentPage} />
            </>
          )
        ) : incidents.error ? (
          <ErrorPanel error={incidents.error} onRetry={retryAll} />
        ) : (
          <p className="muted">불러오는 중…</p>
        )}
      </Section>

      <Section
        title="최근 확인 기록"
        actions={
          <label className="checkbox">
            <input
              type="checkbox"
              checked={failuresOnly}
              onChange={(e) => {
                setFailuresOnly(e.target.checked)
                setCheckPage(0)
              }}
            />
            실패만 보기
          </label>
        }
      >
        {checks.data ? (
          checks.data.totalElements === 0 ? (
            <p className="muted">{failuresOnly ? '실패한 확인이 없습니다.' : '아직 확인 기록이 없습니다.'}</p>
          ) : (
            <>
              <div className="scroll-x">
                <table>
                  <thead>
                    <tr>
                      <th>확인 시각</th>
                      <th>결과</th>
                      <th>응답 코드</th>
                      <th>응답 시간</th>
                      <th>실패 이유</th>
                    </tr>
                  </thead>
                  <tbody>
                    {checks.data.content.map((c) => (
                      <tr key={c.id}>
                        <td>{koreanDateTime(c.checkedAt)}</td>
                        <td className={c.success ? 'text-good' : 'text-bad'}>{c.success ? '성공' : '실패'}</td>
                        <td>{c.statusCode ?? '-'}</td>
                        <td>{responseTimeText(c.responseTimeMs)}</td>
                        <td>{c.success ? '-' : <FailureText reasonText={c.failureReasonText} errorMessage={c.errorMessage} />}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
              <Pagination page={checkPage} totalPages={checks.data.totalPages} onChange={setCheckPage} />
            </>
          )
        ) : checks.error ? (
          <ErrorPanel error={checks.error} onRetry={retryAll} />
        ) : (
          <p className="muted">불러오는 중…</p>
        )}
      </Section>
    </>
  )
}
