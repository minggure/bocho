# 시험 모니터를 API로 등록한다 (이름은 모두 "lt-"로 시작 → cleanup.ps1이 이 이름만 지운다)
#   .\loadtest\register.ps1 -Count 1000
# 섞는 비율: 빠른 대상 80%, 느린 대상(2~3초) 10%, 응답 없는 대상(5초 제한 시간에 걸림) 10%
param(
	[int]$Count = 1000,
	[string]$Api = "http://127.0.0.1:18080",
	[int]$IntervalSeconds = 30
)
$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$sw = [Diagnostics.Stopwatch]::StartNew()
$made = @{ fast = 0; slow = 0; hang = 0 }
for ($i = 1; $i -le $Count; $i++) {
	$r = $i % 10
	if ($r -eq 0) { $kind = "hang"; $url = "http://target:8000/hang/$i" }
	elseif ($r -eq 5) { $kind = "slow"; $url = "http://target:8000/slow/${i}?ms=$(2000 + ($i % 1000))" }
	else { $kind = "fast"; $url = "http://target:8000/fast/$i" }
	$body = @{ name = "lt-$kind-$i"; type = "HTTP"; target = $url; intervalSeconds = $IntervalSeconds; timeoutSeconds = 5 } | ConvertTo-Json
	Invoke-RestMethod -Method Post -Uri "$Api/api/monitors" -ContentType "application/json; charset=utf-8" -Body $body | Out-Null
	$made[$kind]++
	if ($i % 200 -eq 0) { "등록 $i / $Count ($([int]$sw.Elapsed.TotalSeconds)초)" }
}
"등록 끝: 빠름 $($made.fast), 느림 $($made.slow), 응답 없음 $($made.hang) / $([int]$sw.Elapsed.TotalSeconds)초"
