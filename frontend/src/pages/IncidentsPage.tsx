import { Link, useSearchParams } from 'react-router-dom'
import { getIncidents } from '../api/monitors'
import { ErrorPanel, FailureText, Pagination } from '../components/common'
import { usePolling } from '../hooks/usePolling'
import { koreanDateTime } from '../lib/time'

/** 전체 장애 이력(/incidents). "진행 중만"과 페이지는 주소(?open=1&page=2)에 둬서 새로고침해도 유지 */
export default function IncidentsPage() {
  const [params, setParams] = useSearchParams()
  const openOnly = params.get('open') === '1'
  const page = Number(params.get('page') ?? '0') || 0
  const { data, error, refresh } = usePolling(() => getIncidents(page, openOnly), 30_000, `incidents-${page}-${openOnly}`)

  const change = (next: { open?: boolean; page?: number }) => {
    const open = next.open ?? openOnly
    const p = next.page ?? 0
    const search = new URLSearchParams()
    if (open) search.set('open', '1')
    if (p > 0) search.set('page', String(p))
    setParams(search)
  }

  return (
    <>
      <div className="page-header">
        <h1>장애 이력</h1>
        <label className="checkbox">
          <input type="checkbox" checked={openOnly} onChange={(e) => change({ open: e.target.checked })} />
          진행 중만
        </label>
      </div>
      {error !== undefined && <ErrorPanel error={error} onRetry={refresh} />}
      {data && (
        <div className="card table-wrap">
          {data.totalElements === 0 ? (
            <p className="muted">{openOnly ? '진행 중인 장애가 없습니다.' : '장애 기록이 없습니다.'}</p>
          ) : (
            <>
              <table>
                <thead>
                  <tr>
                    <th>모니터</th>
                    <th>시작</th>
                    <th>끝</th>
                    <th>지속 시간</th>
                    <th>이유</th>
                  </tr>
                </thead>
                <tbody>
                  {data.content.map((i) => (
                    <tr key={i.id} className={i.ongoing ? 'row-down' : ''}>
                      <td>
                        <Link to={`/monitors/${i.monitorId}`}>{i.monitorName}</Link>
                      </td>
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
              <Pagination page={page} totalPages={data.totalPages} onChange={(p) => change({ page: p })} />
            </>
          )}
        </div>
      )}
      {!data && error === undefined && <p className="muted">불러오는 중…</p>}
    </>
  )
}
