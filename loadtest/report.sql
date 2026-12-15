-- 부하 테스트 결과 계산 (measure.ps1이 @FROM·@TO를 측정 구간으로 바꿔 실행)
-- 시작 지연(ms) = 확인을 실제로 시작한 시각 - 예정 시각
--   실제 시작 = checked_at(끝난 시각) - response_time_ms
-- 그룹: 모니터 이름 lt-fast / lt-slow / lt-hang
WITH r AS (
  SELECT SUBSTRING_INDEX(SUBSTRING_INDEX(m.name, '-', 2), '-', -1) AS grp,
         c.monitor_id,
         c.scheduled_at,
         GREATEST(0, TIMESTAMPDIFF(MICROSECOND, c.scheduled_at, c.checked_at) / 1000 - c.response_time_ms) AS delay_ms,
         c.success
  FROM check_result c JOIN monitor m ON m.id = c.monitor_id
  WHERE m.name LIKE 'lt-%' AND c.scheduled_at >= @FROM AND c.scheduled_at < @TO
),
ranked AS (
  SELECT grp, delay_ms,
         ROW_NUMBER() OVER (PARTITION BY grp ORDER BY delay_ms) AS rn,
         COUNT(*) OVER (PARTITION BY grp) AS n
  FROM r
)
SELECT grp AS `그룹`,
       MAX(n) AS `확인 수`,
       ROUND(AVG(delay_ms)) AS `시작 지연 평균ms`,
       MAX(CASE WHEN rn = CEIL(n * 0.50) THEN delay_ms END) AS `p50ms`,
       MAX(CASE WHEN rn = CEIL(n * 0.95) THEN delay_ms END) AS `p95ms`,
       MAX(CASE WHEN rn = CEIL(n * 0.99) THEN delay_ms END) AS `p99ms`,
       ROUND(MAX(delay_ms)) AS `최대ms`
FROM ranked GROUP BY grp ORDER BY grp;

-- 한 바퀴: 같은 모니터의 연속 두 확인의 예정 시각 간격 (30초 주기면 30초여야 함)
WITH g AS (
  SELECT SUBSTRING_INDEX(SUBSTRING_INDEX(m.name, '-', 2), '-', -1) AS grp,
         TIMESTAMPDIFF(MICROSECOND,
           LAG(c.scheduled_at) OVER (PARTITION BY c.monitor_id ORDER BY c.scheduled_at), c.scheduled_at) / 1000000 AS gap_s
  FROM check_result c JOIN monitor m ON m.id = c.monitor_id
  WHERE m.name LIKE 'lt-%' AND c.scheduled_at >= @FROM AND c.scheduled_at < @TO
)
SELECT grp AS `그룹`, COUNT(*) AS `간격 수`, ROUND(AVG(gap_s), 2) AS `평균 간격s`, ROUND(MAX(gap_s), 2) AS `최대 간격s`,
       SUM(gap_s > 31) AS `31초 넘은 간격`
FROM g WHERE gap_s IS NOT NULL GROUP BY grp ORDER BY grp;

-- 모니터마다 측정 구간에 몇 번 확인됐나 (기대: 구간 길이 / 30초)
SELECT COUNT(*) AS `모니터 수`, MIN(cnt) AS `최소 확인 수`, ROUND(AVG(cnt), 1) AS `평균 확인 수`, MAX(cnt) AS `최대 확인 수`,
       ROUND(TIMESTAMPDIFF(SECOND, @FROM, @TO) / 30, 1) AS `기대 확인 수`
FROM (SELECT c.monitor_id, COUNT(*) AS cnt FROM check_result c JOIN monitor m ON m.id = c.monitor_id
      WHERE m.name LIKE 'lt-%' AND c.scheduled_at >= @FROM AND c.scheduled_at < @TO GROUP BY c.monitor_id) x;

-- 실패 이유별 (hang 그룹은 TIMEOUT이 정상)
SELECT SUBSTRING_INDEX(SUBSTRING_INDEX(m.name, '-', 2), '-', -1) AS `그룹`, c.success AS `성공`,
       COALESCE(c.failure_reason, '-') AS `실패 이유`, COUNT(*) AS `건수`
FROM check_result c JOIN monitor m ON m.id = c.monitor_id
WHERE m.name LIKE 'lt-%' AND c.scheduled_at >= @FROM AND c.scheduled_at < @TO
GROUP BY 1, 2, 3 ORDER BY 1, 2, 3;
