import { Bar, CartesianGrid, ComposedChart, Legend, Line, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import type { ResponseTimes } from '../api/types'
import { koreanDateTime, koreanShort } from '../lib/time'

/**
 * 응답 시간 그래프. 서버가 구간(24h=5분, 7d=1시간, 30d=6시간)으로 묶어 준 값을 그대로 그린다.
 * - 파란 선: 구간 평균 응답 시간(성공한 확인만), 연한 선: 구간 최대
 * - 빨간 막대(오른쪽 눈금): 그 구간의 실패 수 → 실패 구간이 눈에 띈다
 * - 확인이 없던 구간은 값이 없어 선이 끊긴다(값이 적으면 점으로 찍는다)
 */
export default function ResponseTimeChart({ data }: { data: ResponseTimes }) {
  const rows = data.buckets.map((b) => ({
    start: b.start,
    avg: b.avgResponseTimeMs,
    max: b.maxResponseTimeMs,
    failures: b.failures > 0 ? b.failures : null,
    checks: b.checks,
  }))
  const hasData = data.buckets.some((b) => b.checks > 0)
  // 값이 몇 개 없으면(새 모니터) 선이 이어지지 않아 안 보이므로 점으로 찍는다
  const sparse = rows.filter((r) => r.avg !== null).length < 30
  if (!hasData) {
    return <p className="muted chart-empty">이 기간에 확인 기록이 없습니다.</p>
  }
  return (
    <div className="chart">
      <ResponsiveContainer width="100%" height={260}>
        <ComposedChart data={rows} margin={{ top: 8, right: 8, bottom: 0, left: 0 }}>
          <CartesianGrid strokeDasharray="3 3" stroke="#e5e7eb" />
          <XAxis dataKey="start" tickFormatter={koreanShort} minTickGap={40} fontSize={12} />
          <YAxis yAxisId="ms" unit="ms" fontSize={12} width={64} />
          <YAxis yAxisId="fail" orientation="right" allowDecimals={false} fontSize={12} width={32} />
          <Tooltip
            labelFormatter={(value) => `${koreanDateTime(String(value))}부터 ${data.bucketMinutes}분`}
            formatter={(value, name) => [value === null ? '-' : value, name]}
          />
          <Legend />
          <Bar yAxisId="fail" dataKey="failures" name="실패 수" fill="#ef4444" barSize={6} />
          <Line yAxisId="ms" dataKey="max" name="최대(ms)" stroke="#93c5fd" dot={false} connectNulls={false} isAnimationActive={false} />
          <Line yAxisId="ms" dataKey="avg" name="평균(ms)" stroke="#2563eb" strokeWidth={2} dot={sparse ? { r: 2 } : false} connectNulls={false} isAnimationActive={false} />
        </ComposedChart>
      </ResponsiveContainer>
    </div>
  )
}
