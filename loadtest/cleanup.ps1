# 시험 모니터("lt-"로 시작)를 API로 모두 지운다. 시험 환경을 통째로 없애려면 그다음
#   docker compose -p bocho-loadtest -f docker-compose.server.yml -f loadtest/docker-compose.loadtest.yml down -v
param([string]$Api = "http://127.0.0.1:18080")
$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [Text.Encoding]::UTF8
# 먼저 모든 페이지에서 "lt-" 모니터 id를 모은 뒤 지운다 (지우면서 페이지를 넘기면 건너뛰는 항목이 생김)
$ids = @()
$page = 0
do {
	$res = Invoke-RestMethod "$Api/api/monitors?size=100&page=$page"
	$ids += @($res.content | Where-Object { $_.name -like "lt-*" } | ForEach-Object { $_.id })
	$page++
} while ($page -lt $res.totalPages)
foreach ($id in $ids) { Invoke-RestMethod -Method Delete "$Api/api/monitors/$id" | Out-Null }
"시험 모니터 $($ids.Count)개 삭제"
