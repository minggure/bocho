# Bocho (보초)

등록한 서버 주소를 지켜보다가 장애가 생기면 알림을 보내는 서버 모니터링 서비스 — Java 21 + Spring Boot 백엔드 포트폴리오.

## 기술 스택

| 구분 | 기술 | 상태 |
|---|---|---|
| Language | Java 21 | 적용 |
| Framework | Spring Boot 4.2 (Gradle Kotlin DSL) | 적용 |
| Database | MySQL 8.4 | 적용 |
| Cache / Lock | Redis 8 | 적용 |
| Messaging | Kafka 4 (KRaft) | 적용 |
| Infra | Docker / docker-compose | 적용 |
| Frontend | React 19 + TypeScript (Vite, React Router, Recharts) | 적용 |

## 화면

브라우저 하나로 모니터 등록·상태 확인·장애 이력을 본다(`frontend/`, 실행 방법은 아래 [화면 실행](#화면-실행)). 아래 캡처는 데모용으로 24시간 확인 기록을 넣은 로컬 환경이며, 디스코드 Webhook은 화면 어디에도 원문이 나오지 않는다(끝 4자리만).

| 대시보드 — 10초마다 자동 새로고침, 장애 모니터가 맨 위 |
|---|
| ![대시보드](docs/screenshots/dashboard.png) |

| 모니터 상세 — 가동률 24h·7d·30d, 응답 시간 그래프(빨간 막대 = 실패), 장애 이력·확인 기록 |
|---|
| ![모니터 상세](docs/screenshots/monitor-detail.png) |

| 모니터 등록 — 방식별 입력 예시, 잘못 넣으면 서버가 알려 준 이유가 칸 아래에 |
|---|
| ![모니터 등록](docs/screenshots/monitor-form.png) |

## 아키텍처

```mermaid
flowchart LR
    User(["👤 사용자"]) --> FE["React 대시보드"]
    FE -->|REST API| API

    subgraph APP["Bocho (Spring Boot)"]
        API["API<br/>모니터 등록·조회"]
        SCH["Scheduler<br/>체크 주기 관리"]
        WK["Worker<br/>HTTP · TCP · Ping 체크"]
        PR["Processor<br/>결과 저장 · 장애 판정"]
        NT["Notifier<br/>알림 전송"]
    end

    subgraph KAFKA["Kafka"]
        T1[["check.request"]]
        T2[["check.result"]]
        T3[["monitor.status-changed"]]
    end

    SCH --> T1 --> WK
    WK -->|헬스체크| TGT(("감시 대상 서버"))
    WK --> T2 --> PR
    PR -->|UP ↔ DOWN 변경 시| T3 --> NT
    NT --> DC["Discord"]

    API <--> DB[("MySQL<br/>모니터 · 체크 이력 · 장애 이력")]
    PR --> DB
    PR <--> RD[("Redis<br/>현재 상태 · 실패 카운트 · 락 · 캐시")]
    SCH <--> RD
    API <--> RD
```

### 흐름 요약
1. **Scheduler**가 체크 시각이 된 모니터를 `check.request`에 발행한다 (Redis 락으로 중복 방지).
2. **Worker** 여러 개가 나눠 받아 대상 서버를 동시에 체크하고 결과를 `check.result`에 발행한다.
3. **Processor**가 결과를 MySQL에 저장하고, Redis의 연속 실패 횟수로 장애를 판정한다.
4. 상태가 바뀌면 `monitor.status-changed`에 발행하고, **Notifier**가 디스코드로 알린다.
5. **React** 대시보드는 API로 모니터를 등록하고 상태와 이력을 조회한다.

### 스케줄러 동작 (구현됨)

```
Redis ZSET  bocho:schedule   member = monitorId, score = 다음 체크 시각(ms)
   ┌──────────────┬──────────────┬──────────────┐
   │ 7 @ 10:00:00 │ 3 @ 10:00:05 │ 9 @ 10:01:00 │  ← score 순으로 정렬
   └──────────────┴──────────────┴──────────────┘
        ▲ 매초 "score ≤ 지금"만 앞에서 꺼냄 (최대 500개)
        │
 [스케줄러] ─ SET bocho:lock:scheduler <토큰> EX 30 NX ─▶ 락을 얻은 인스턴스 하나만 실행
        │
        ├─ DB에서 모니터 정보 조회 → check.request 발행 (키 = monitorId, Webhook URL 제외)
        └─ 발행 성공 → score = 지금 + 주기 / 실패 → score 유지(다음 차례 재시도)
```

- 등록·재개하면 즉시 첫 체크, 정지·삭제하면 스케줄에서 제거된다. DB 커밋이 끝난 뒤에만 Redis에 반영된다.
- 앱이 시작될 때 DB 기준으로 스케줄을 다시 맞춘다. Redis가 비워져도 복구된다.
- 앱을 여러 대 띄워도 Redis 분산 락 덕분에 같은 체크가 한 번만 발행된다.

### 워커 동작 (구현됨)

워커는 `check.request`를 컨슈머 그룹 `bocho-worker`(컨슈머 3개 = 파티션 3개)로 소비하고, 지시서 1장마다 **가상 스레드** 1개로 HTTP(GET, 응답 코드 범위)·TCP(포트 연결)·PING(OS `ping` 명령)을 확인한 뒤 결과를 `check.result`(키 = monitorId, JSON)에 발행한다. 동시에 최대 200건, 같은 모니터는 차례대로 처리하고, 느린 대상이 있어도 다른 모니터는 기다리지 않는다. 결과 저장·장애 판정은 하지 않는다(5단계). 형식이 깨졌거나 예정 시각보다 60초 넘게 지난 지시서는 건너뛰고, 처리 건수는 10초마다 한 줄로 로그에 남긴다.

- **SSRF 차단**: 기본으로 내부 주소(localhost, 사설·루프백·링크 로컬 IP 등)는 확인하지 않는다. 등록 API는 내부 IP·localhost 직접 입력을 400으로 거절하고, 워커는 DNS로 푼 IP를 검사한 뒤 그 IP로만 접속한다(리다이렉트는 따라가지 않음). 개발할 때만 `.env`의 `BOCHO_ALLOW_PRIVATE_TARGETS=true`로 허용한다.

### 결과처리기 동작 (구현됨)

결과처리기는 `check.result`를 컨슈머 그룹 `bocho-processor`(컨슈머 3개)로 **묶음** 소비해 MySQL `check_result`에 INSERT 한 문장으로 저장하고(같은 `requestId`는 한 번만), Redis의 모니터별 연속 실패 횟수로 상태를 판정한다. **연속 3번 실패하면 DOWN**, DOWN 중 성공 1번이면 UP(복구)이며, 상태가 **바뀔 때만** 장애 이력(`incident`)을 열고 닫고 `monitor.status-changed`(키 = monitorId)에 이벤트를 발행한다. 첫 성공(UNKNOWN → UP)은 알리지 않고, `PING_UNAVAILABLE`과 늦게 도착한 결과는 판정에 쓰지 않는다. 이벤트는 상태 변경과 같은 트랜잭션으로 아웃박스 표(`status_event_outbox`)에 저장한 뒤 1초마다 Kafka로 보내므로, Kafka가 잠시 죽어도 사라지지 않는다. 확인 기록은 30일 뒤 매일 새벽 나눠서 삭제하고, 장애 이력은 영구 보관한다. 모니터 조회 응답에는 `lastCheckedAt`(마지막 확인), `statusChangedAt`(상태 변경 시각)이 들어 있다.

### 알림 동작 (구현됨)

알림은 `monitor.status-changed`를 컨슈머 그룹 `bocho-notifier`로 받아 `notification` 표(보낼 알림함)에 PENDING으로 넣기만 하고, 발송기가 1초마다 모니터별로 가장 오래된 알림 한 건씩 그 모니터의 디스코드 Webhook(보내는 순간 DB에서 읽음)으로 장애(빨강)·복구(초록, 장애 시간 포함) 카드를 보낸다. 디스코드가 429면 알려 준 시간 뒤에, 5xx·연결 실패·시간 초과면 1·2·4…최대 30초 간격으로 **1시간 동안** 다시 보내고(회사 인터넷이 잠깐 끊겨도 알림이 빠지지 않게), 404 같은 4xx는 바로 포기한다. 끝내 못 보낸 통보는 FAILED로 남기고 `monitor.status-changed.dlq` 토픽에 보관한다. 재시도 상태가 DB에 있어 앱을 재시작해도 이어서 보내고, 한 모니터가 재시도 중이어도 다른 모니터 알림은 바로 나간다. 같은 통보(eventId)는 한 번만 보내고, 앱이 2대여도 보내기 전에 알림을 "맡는" 표시(조건부 UPDATE)를 해서 한 대만 보낸다. 같은 모니터의 복구 알림은 장애 알림이 끝난 뒤에 나간다. 1시간 지난 통보와 Webhook이 없는 모니터는 보내지 않는다(SKIPPED). 알림 문구에는 `@everyone` 같은 멘션이 울리지 않고, Webhook 토큰은 로그·에러 응답·DLQ에 남지 않는다.

### 조회 API 동작 (구현됨)

8단계 화면이 쓸 읽기 전용 API다. 대시보드는 모니터 수와 상관없이 SELECT 5번으로 계산하고(N+1 없음) 결과를 Redis에 최대 5초 두되, 상태가 바뀌거나 모니터를 등록·수정·삭제·정지·재개하면 커밋 직후 캐시를 지워 다음 요청부터 바로 새 값이 나온다. Redis가 멈추거나 죽어도 300ms만 기다리고 DB에서 계산해 200으로 답한다(응답 헤더 `X-Cache: HIT/MISS`). 응답 시간 그래프는 원본 기록 대신 구간(24h=5분, 7d=1시간, 30d=6시간) 평균으로 묶어 보낸다. 시각은 모두 `+09:00`, 실패 이유는 코드와 한국어 설명(`TIMEOUT` / `응답 시간 초과`)을 함께 준다. Webhook 주소는 어떤 응답에도 나오지 않는다.

**가동률(시간 기준)** = (감시 시간 − 장애 시간) ÷ 감시 시간. 감시 시간은 기간(24시간·7일·30일)에서 **일시정지한 시간**과 등록 전 시간을 뺀 것이고, 장애 시간은 장애 이력(연속 3번 실패로 DOWN이 된 때부터 복구까지 = 디스코드 장애 알림부터 복구 알림까지) 중 정지와 겹친 부분을 뺀 것이다. 그래서 점검하려고 정지해 둔 시간은 가동률을 깎지 않는다. 예: 24시간 중 1시간 장애 → 95.83%. 소수 둘째 자리에서 **버림**이라 장애가 조금이라도 있으면 100.00이 나오지 않고, 감시한 시간이 없으면(기간 내내 정지) `null`이다. 정지 이력(`monitor_pause`)은 7단계 배포부터 쌓이므로 그 전의 정지 기간은 알 수 없다(배포 때 이미 정지 중이던 모니터는 마지막 수정 시각부터 정지로 기록).

### 화면 동작 (구현됨)

React + TypeScript 화면 4개(대시보드 `/`, 모니터 상세 `/monitors/:id`, 등록·수정 `/monitors/new`·`/monitors/:id/edit`, 장애 이력 `/incidents`)가 위 조회 API와 모니터 API만 부른다(백엔드 변경 없음). 대시보드는 10초마다 `GET /api/dashboard`를 다시 부르고(브라우저 탭이 안 보이면 쉼), 서버 캐시가 상태 변경 즉시 지워지므로 백엔드가 DOWN으로 판정한 뒤 **10초 안에** 빨강으로 바뀐다(실측 2회 8.7초·9.3초). 응답 타입은 `frontend/src/api/types.ts` 한 파일에 백엔드 DTO와 같은 모양으로 모아 두었다. 수정 화면의 Webhook은 "변경 안 함(null) / 새 주소 / 삭제(빈 문자열)" 중 고르고, 서버가 준 입력 오류(`fieldErrors`)는 해당 칸 아래에 그대로 보인다. 백엔드가 꺼져 있으면 하얀 화면 대신 "서버에 연결할 수 없습니다"와 다시 시도 버튼이 나온다.

## 실행

사전 준비: Docker Desktop, JDK 21

```bash
# 1. 환경변수 파일 만들기 (필요하면 비밀번호 수정)
cp .env.example .env

# 2. 인프라 실행 (MySQL, Redis, Kafka, Kafka UI)
docker compose up -d

# 3. 앱 실행
./gradlew bootRun   # Windows: gradlew.bat bootRun
```

- API 문서 (Swagger UI): http://localhost:8080/swagger-ui.html
- OpenAPI 스펙(JSON): http://localhost:8080/v3/api-docs
- 상태 확인: http://localhost:8080/actuator/health
- DB 테이블은 앱 시작 시 Flyway(`src/main/resources/db/migration`)가 만듭니다.
- 테스트(`./gradlew build`)는 Testcontainers가 컨테이너를 직접 띄우므로 `docker compose`를 켜지 않아도 됩니다 (Docker만 실행 중이면 됨).

**Windows PowerShell에서 실행할 때** (같은 순서, 프로젝트 폴더에서)

```powershell
Copy-Item .env.example .env        # 처음 한 번
docker compose up -d
.\gradlew.bat bootRun
```

- `docker`를 찾을 수 없다고 나오면 그 창에서만 경로를 더한다(이 PC는 Docker Desktop이 사용자 폴더에 설치돼 있음):
  ```powershell
  $env:Path += ";$env:LOCALAPPDATA\Programs\DockerDesktop\resources\bin"
  ```
  다른 PC라면(Docker Desktop을 모든 사용자용으로 설치) `$env:Path += ";C:\Program Files\Docker\Docker\resources\bin"`
- `.\gradlew.bat`가 `JAVA_HOME is not set` 또는 Java 버전 오류를 내면 그 창에서만 JDK 21 경로를 지정하고 다시 실행한다(IntelliJ가 받은 JDK 기준, 다른 곳에 설치했다면 그 경로로):
  ```powershell
  $env:JAVA_HOME = "$env:USERPROFILE\.jdks\openjdk-21.0.2"
  ```

### 화면 실행

백엔드(위 1~3번, http://localhost:8080)와 `docker compose`가 **먼저 켜져 있어야** 합니다. Node.js 20 이상이 필요합니다(설치 확인: `node -v`).

```powershell
cd frontend
npm.cmd install     # 처음 한 번 (node_modules 폴더가 생김)
npm.cmd run dev     # → 브라우저에서 http://localhost:5173
```

- **`npm`이 아니라 `npm.cmd`로 치는 이유:** Windows PowerShell 5.1은 처음에 스크립트 실행이 막혀 있어서(실행 정책 Restricted) `npm`만 치면 `npm.ps1 파일을 로드할 수 없습니다`(PSSecurityException)로 실패한다. `npm.cmd`는 PC 설정을 바꾸지 않고 바로 된다.
  - (선택) `npm`으로 치고 싶다면 한 번만 `Set-ExecutionPolicy -Scope CurrentUser RemoteSigned`를 실행한다. 내 계정의 PowerShell 설정을 바꾸는 명령이다(내 PC에서 만든 스크립트는 실행 허용, 인터넷에서 받은 스크립트는 서명 필요). 바꾸지 않아도 `npm.cmd`로 모든 명령이 된다.

- 화면(5173)이 `/api` 요청을 백엔드(8080)로 대신 넘겨 주므로(Vite 프록시) 백엔드에 CORS 설정이 없어도 됩니다.
- 끄려면 그 창에서 `Ctrl + C`. 자세한 내용은 [`frontend/README.md`](frontend/README.md).
- 운영용 배포(스프링에 포함하거나 nginx로 서빙)는 9단계에서 정합니다.

### 포트

| 서비스 | 호스트 포트 | 비고 |
|---|---|---|
| Bocho 앱 | 8080 | |
| MySQL | 3307 | 로컬 MySQL(3306)과 충돌하지 않도록 3307 사용 |
| Redis | 6379 | |
| Kafka | 9092 | 컨테이너끼리는 `kafka:29092` |
| Kafka UI | 8089 | http://localhost:8089 |
| 화면 (Vite 개발 서버) | 5173 | http://localhost:5173 (`npm.cmd run dev`) |

## API

자세한 요청·응답 형식은 Swagger UI에서 확인하고 바로 실행해 볼 수 있습니다.

| 메서드 | 경로 | 설명 |
|---|---|---|
| POST | `/api/monitors` | 모니터 등록 |
| GET | `/api/monitors?page=0&size=20` | 모니터 목록 (최신 등록순) |
| GET | `/api/monitors/{id}` | 모니터 상세 |
| PUT | `/api/monitors/{id}` | 모니터 수정 |
| DELETE | `/api/monitors/{id}` | 모니터 삭제 |
| PATCH | `/api/monitors/{id}/pause` | 일시정지 |
| PATCH | `/api/monitors/{id}/resume` | 재개 |
| POST | `/api/monitors/{id}/test-notification` | 디스코드 테스트 알림 보내기 |
| GET | `/api/dashboard` | 대시보드: UP/DOWN/UNKNOWN/정지 개수, 진행 중 장애 수, 못 보낸 알림(FAILED) 수 + 모니터별 상태·마지막 확인·24시간 가동률 |
| GET | `/api/monitors/{id}/uptime` | 가동률 24h / 7d / 30d (+ 기간별 장애 횟수·장애 시간·정지 시간) |
| GET | `/api/monitors/{id}/checks?page=0&size=20&from=&to=&success=` | 확인 기록 (최신순, 기간·성공/실패 필터) |
| GET | `/api/monitors/{id}/response-times?range=24h` | 응답 시간 그래프 (구간 평균·최대, 확인 수, 실패 수) |
| GET | `/api/monitors/{id}/incidents?page=0&size=20` | 그 모니터의 장애 이력 (최신순) |
| GET | `/api/incidents?status=OPEN` | 전체 장애 이력 (`OPEN` 진행 중만 / `CLOSED` 끝난 것만 / 생략 전부) |

- 페이지 크기는 최대 100. 없는 모니터는 404(`MONITOR_NOT_FOUND`), 잘못된 `range`·날짜·`status`는 400(`INVALID_INPUT`).
- `from`/`to`는 오프셋을 붙인 시각(`2026-12-10T09:00:00+09:00`). 주소창·curl에서는 `+`를 `%2B`로 적는다.

## 내 디스코드에 알림 받기

모니터마다 디스코드 채널을 하나 정해 두면, 장애가 나면 🔴 빨간 카드, 복구되면 🟢 초록 카드(장애 시간 포함)가 그 채널에 올라옵니다.

> 2026-12-09에 실제 디스코드 채널로 테스트·장애·복구 카드가 오는 것과 아래 메뉴 경로를 사용자가 직접 확인했습니다.

1. **채널 정하기**: 알림을 받을 디스코드 서버에서 채널을 고릅니다(예: `#서버-알림`). 그 서버에서 **웹후크 관리** 권한이 있어야 합니다(서버를 만든 사람이면 있음).
2. **웹후크 만들기**: 채널 이름 옆 **톱니바퀴(채널 편집)** → **연동** → **웹후크** → **새 웹후크** → 이름(예: `Bocho`)과 채널 확인.
3. **URL 복사**: **웹후크 URL 복사**를 누릅니다. `https://discord.com/api/webhooks/숫자/긴문자열` 모양입니다.
   - 이 주소를 아는 사람은 누구나 그 채널에 글을 쓸 수 있습니다. 비밀번호처럼 다루고, 채팅·깃허브에 올리지 마세요. 새면 디스코드에서 웹후크를 지우고 새로 만드세요.
4. **모니터에 넣기**: 등록할 때 `discordWebhookUrl`에 넣습니다. 이미 등록한 모니터는 수정(PUT)으로 넣습니다(PUT은 전체 수정이라 다른 값도 함께 보냄).
   ```bash
   curl -s -X POST localhost:8080/api/monitors -H 'Content-Type: application/json' --data-binary @- <<'EOF'
   {"name":"배차 ERP","type":"HTTP","target":"https://erp.example.com/health","intervalSeconds":60,
    "discordWebhookUrl":"https://discord.com/api/webhooks/숫자/긴문자열"}
   EOF
   ```
   - 본문을 `-d '…'` 대신 `<<'EOF'`로 넘기는 이유: Windows Git Bash에서는 `-d` 안의 한글이 깨져 400(`INVALID_INPUT`)이 난다(직접 확인). 위 방식은 Git Bash에서 한글 이름이 그대로 등록된다. 이름이 영문뿐이면 `-d '…'`도 된다.
   조회 응답에는 주소 대신 `"hasDiscordWebhook":true`, 끝 4자리만 보이는 `discordWebhookMasked`가 나옵니다.
5. **테스트 알림**: 등록한 모니터 id로 보내 봅니다. 채널에 `🔔 [테스트] 배차 ERP — Bocho 알림 연결 확인`이 오면 끝입니다.
   ```bash
   curl -s -X POST localhost:8080/api/monitors/1/test-notification
   ```
   | 응답 | 뜻 |
   |---|---|
   | 200 `{"status":"SENT",…}` | 디스코드가 받음 |
   | 400 `NO_WEBHOOK` | 이 모니터에 웹후크가 없음 |
   | 502 `DISCORD_FAILED` (디스코드 응답 코드 401·404) | 웹후크가 지워졌거나 주소가 틀림 → 2~4번 다시 |
