# 부하를 걸어 둔 채 일정 시간 동안 CPU·메모리, Kafka 밀림(lag)을 재고, 끝나면 DB로 지연을 계산한다
#   .\loadtest\measure.ps1 -Minutes 10
# 결과: loadtest\results\<시각>\ (stats.csv, lag.csv, worker.log, report.txt)
param(
	[int]$Minutes = 10,
	[int]$WarmupSeconds = 120,
	[string]$Project = "bocho-loadtest",
	[int]$SampleSeconds = 15
)
$ErrorActionPreference = "Stop"
# Windows PowerShell 5.1은 외부 프로그램과 주고받는 글자를 기본으로 한국어 ANSI(CP949)로 다뤄서 mysql의 한글이 깨진다 → UTF-8로
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$OutputEncoding = [Text.Encoding]::UTF8
$PSDefaultParameterValues["Set-Content:Encoding"] = "UTF8"
$PSDefaultParameterValues["Add-Content:Encoding"] = "UTF8"
$root = Split-Path -Parent $PSScriptRoot
$out = Join-Path $PSScriptRoot ("results\" + (Get-Date -Format "yyyyMMdd-HHmmss"))
New-Item -ItemType Directory -Force $out | Out-Null
$app = "$Project-app"; $kafka = "$Project-kafka"; $mysql = "$Project-mysql"

"예열 ${WarmupSeconds}초 (등록 직후의 첫 바퀴는 재지 않음)"
Start-Sleep -Seconds $WarmupSeconds
$from = (Get-Date).ToString("yyyy-MM-dd HH:mm:ss")
"측정 시작 $from, ${Minutes}분"
"time,container,cpu,mem" | Set-Content "$out\stats.csv"
"time,group,lag" | Set-Content "$out\lag.csv"
$end = (Get-Date).AddMinutes($Minutes)
while ((Get-Date) -lt $end) {
	$t = (Get-Date).ToString("HH:mm:ss")
	docker stats --no-stream --format "{{.Name}},{{.CPUPerc}},{{.MemUsage}}" $app $mysql $kafka "$Project-redis" |
		ForEach-Object { "$t,$_" } | Add-Content "$out\stats.csv"
	# 그룹별 밀린 메시지 수 합계 (LAG 열)
	$lines = docker exec $kafka /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server kafka:29092 --describe --all-groups 2>$null
	$lines | Where-Object { $_ -match '^bocho-' } | ForEach-Object {
		$c = $_ -split '\s+'
		[pscustomobject]@{ group = $c[0]; lag = [long]($c[5] -replace '-', '0') }
	} | Group-Object group | ForEach-Object { "$t,$($_.Name),$(($_.Group | Measure-Object lag -Sum).Sum)" } |
		Add-Content "$out\lag.csv"
	Start-Sleep -Seconds $SampleSeconds
}
$to = (Get-Date).ToString("yyyy-MM-dd HH:mm:ss")
"측정 끝 $to"
docker logs --since "$($Minutes + 1)m" $app 2>&1 | Select-String "워커 집계" | ForEach-Object { $_.Line } | Set-Content "$out\worker.log"

# 지연 계산은 DB에서 (report.sql). 시작 지연 = (끝난 시각 - 응답 시간) - 예정 시각
$sql = (Get-Content -Raw -Encoding UTF8 "$PSScriptRoot\report.sql").Replace('@FROM', "'$from'").Replace('@TO', "'$to'")
$envs = @{}; Get-Content "$root\.env" | Where-Object { $_ -match '^\s*([A-Z_]+)=(.*)$' } | ForEach-Object { $envs[$Matches[1]] = $Matches[2] }
$sql | docker exec -i -e "MYSQL_PWD=$($envs.MYSQL_PASSWORD)" $mysql mysql -u $envs.MYSQL_USER $envs.MYSQL_DATABASE --table |
	Set-Content "$out\report.txt"

# 요약
Get-Content "$out\report.txt"
$peak = Get-Content "$out\worker.log" | ForEach-Object { if ($_ -match '최대 (\d+)') { [int]$Matches[1] } } | Measure-Object -Maximum
"워커 최대 동시 진행: $($peak.Maximum)"
$lag = Import-Csv "$out\lag.csv" | Measure-Object lag -Maximum -Average
"Kafka 밀림(그룹별 표본): 최대 $($lag.Maximum), 평균 $([math]::Round($lag.Average, 1))"
$appStats = Import-Csv "$out\stats.csv" | Where-Object container -eq $app
$cpu = $appStats | ForEach-Object { [double]($_.cpu -replace '%', '') } | Measure-Object -Average -Maximum
"앱 CPU: 평균 $([math]::Round($cpu.Average, 1))%, 최대 $($cpu.Maximum)% (100% = 코어 1개)"
"앱 메모리(마지막): $(($appStats | Select-Object -Last 1).mem)"
"결과 폴더: $out"
