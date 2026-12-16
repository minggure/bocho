# 내 디스코드에 알림 받기

> README에서 옮긴 안내다(2026-12-16 README 재작성). 메뉴 이름은 디스코드 화면 기준.

모니터마다 디스코드 채널을 하나 정해 두면, 장애가 나면 🔴 빨간 카드, 복구되면 🟢 초록 카드(장애 시간 포함)가 그 채널에 올라옵니다.

> 2026-12-09에 실제 디스코드 채널로 테스트·장애·복구 카드가 오는 것과 아래 메뉴 경로를 사용자가 직접 확인했습니다.

1. **채널 정하기**: 알림을 받을 디스코드 서버에서 채널을 고릅니다(예: `#서버-알림`). 그 서버에서 **웹후크 관리** 권한이 있어야 합니다(서버를 만든 사람이면 있음).
2. **웹후크 만들기**: 채널 이름 옆 **톱니바퀴(채널 편집)** → **연동** → **웹후크** → **새 웹후크** → 이름(예: `Bocho`)과 채널 확인.
3. **URL 복사**: **웹후크 URL 복사**를 누릅니다. `https://discord.com/api/webhooks/숫자/긴문자열` 모양입니다.
   - 이 주소를 아는 사람은 누구나 그 채널에 글을 쓸 수 있습니다. 비밀번호처럼 다루고, 채팅·깃허브에 올리지 마세요. 새면 디스코드에서 웹후크를 지우고 새로 만드세요.
4. **모니터에 넣기**: 화면에서 모니터 등록·수정의 **디스코드 Webhook** 칸에 붙여 넣는 것이 가장 쉽습니다. API로 넣으려면(PowerShell):
   ```powershell
   $body = '{"name":"사내 ERP","type":"HTTP","target":"https://erp.example.com/health","intervalSeconds":60,
     "discordWebhookUrl":"https://discord.com/api/webhooks/숫자/긴문자열"}'
   Invoke-RestMethod -Method Post http://localhost:8080/api/monitors -ContentType "application/json; charset=utf-8" `
     -Body ([Text.Encoding]::UTF8.GetBytes($body))
   ```
   - 본문을 `[Text.Encoding]::UTF8.GetBytes(…)`로 넘기는 이유: Windows PowerShell 5.1은 문자열 본문의 한글을 깨뜨려 보낸다. 바이트로 넘기면 한글 이름이 그대로 등록된다.
   - 이미 등록한 모니터는 수정(PUT `/api/monitors/{id}`)으로 넣습니다(PUT은 전체 수정이라 다른 값도 함께 보냄).
   - 응답 화면에서 한글 이름이 `ë°°…`처럼 보여도 저장은 정상이다(5.1이 응답을 읽을 때만 깨짐, 화면·`curl.exe`로는 정상).
   조회 응답에는 주소 대신 `"hasDiscordWebhook":true`, 끝 4자리만 보이는 `discordWebhookMasked`가 나옵니다.
5. **테스트 알림**: 화면의 모니터 상세에서 **테스트 알림** 버튼, 또는 등록한 모니터 id로(PowerShell). 채널에 `🔔 [테스트] 사내 ERP — Bocho 알림 연결 확인`이 오면 끝입니다.
   ```powershell
   Invoke-RestMethod -Method Post http://localhost:8080/api/monitors/1/test-notification
   ```
   | 응답 | 뜻 |
   |---|---|
   | 200 `{"status":"SENT",…}` | 디스코드가 받음 |
   | 400 `NO_WEBHOOK` | 이 모니터에 웹후크가 없음 |
   | 502 `DISCORD_FAILED` (디스코드 응답 코드 401·404) | 웹후크가 지워졌거나 주소가 틀림 → 2~4번 다시 |
