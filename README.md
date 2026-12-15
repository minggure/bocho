# Bocho (보초)

[![CI](https://github.com/minggure/bocho/actions/workflows/ci.yml/badge.svg)](https://github.com/minggure/bocho/actions/workflows/ci.yml)

등록한 서버 주소를 30초~하루 간격으로 확인하다가 **연속 3번 실패하면 디스코드로 장애 알림**, 살아나면 복구 알림(장애 시간 포함)을 보내는 서버 모니터링 서비스 — Java 21 + Spring Boot 백엔드 포트폴리오. 회사 PC 한 대에서 `docker compose` 명령 한 번으로 24시간 돈다.

**숫자로 보면**
- 모니터 **1,000개**(30초 주기, 느린·응답 없는 대상 20% 섞음)를 10분 돌려 확인 시작 지연 **p95 0.72초·최대 0.93초**, 1,000개 모두 빠짐없이 30.4초 간격으로 확인 (앱 CPU 평균 7%, 메모리 534MiB) → [부하 테스트](docs/load-test.md)
- 테스트 **225개**(Testcontainers로 진짜 MySQL·Redis·Kafka를 띄워서) — push마다 GitHub Actions에서 실행
- Redis가 멈췄을 때 API **60~122초 → 4초**, 회사 인터넷이 끊겼을 때 거짓 장애 알림 **0건** (아래 [트러블슈팅](#트러블슈팅))

| 구분 | 기술 |
|---|---|
| Backend | Java 21 (가상 스레드), Spring Boot 4.2, Gradle Kotlin DSL |
| Data | MySQL 8.4 (Flyway), Redis 8 (일정표·락·실패 수·캐시) |
| Messaging | Kafka 4 (KRaft) |
| Frontend | React 19 + TypeScript (Vite, React Router, Recharts) |
| Infra | Docker (멀티 스테이지 이미지), docker compose, GitHub Actions |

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

### 배포 구성 (회사 PC)

```
브라우저(이 PC만) ─▶ 127.0.0.1:8080 ─▶ [app 컨테이너] 화면(정적 파일) + API + 스케줄러·워커·결과처리·알림
                                         │ 컨테이너끼리만: mysql:3306 · redis:6379 · kafka:29092 (밖으로 안 열림)
                                         └─ restart: unless-stopped, healthcheck 통과 순서대로 시작
```


## 설계 근거 (왜 이렇게 만들었나)

**1. 스케줄러와 워커를 나누고 사이에 Kafka를 뒀다.** 스케줄러는 "지금 확인할 모니터"를 `check.request`에 넣기만 하고 대상에 접속하지 않는다. 확인은 워커가 한다. 그래서 응답이 5초 걸리는 대상이 있어도 다음 확인 일정이 밀리지 않는다(부하 테스트: 느린 대상·응답 없는 대상·빠른 대상의 시작 지연 p95가 모두 715ms). 워커·결과처리기·알림은 각자 컨슈머 그룹이라 따로 늘릴 수 있고, 결과처리기가 잠깐 멈춰도 결과는 Kafka에 남는다.

**2. 락은 두 가지를 쓴다 — Redis 락과 DB `FOR UPDATE`.**
- **Redis 락**(`SET … NX EX 30`): 앱이 여러 대일 때 **스케줄러 한 대만** 돌게 한다. 1초마다 잡는 가벼운 락이라 DB에 부담을 주지 않고, 앱이 죽으면 30초 뒤 저절로 풀린다. 내 토큰일 때만 푼다.
- **DB `FOR UPDATE`**: **상태 변경**(UP→DOWN)은 장애 이력·통보함 행과 **같은 트랜잭션**이어야 하므로 DB 행 잠금으로 막는다. 모니터 행을 잠그고 지금 상태를 다시 읽어 이미 DOWN이면 아무것도 안 한다(같은 결과 묶음을 8곳에서 동시에 처리해도 DOWN 통보 1건).
- 기준: "틀려도 다음 차례에 맞춰지는 조율"은 Redis, "한 번만 일어나야 하는 데이터 변경"은 DB.

**3. 아웃박스.** 상태 변경과 "통보할 이벤트"를 같은 트랜잭션으로 DB 표(`status_event_outbox`)에 저장하고, 1초마다 Kafka로 보낸다. DB 저장 뒤 Kafka에 바로 보내다 Kafka가 죽어 있으면 상태는 DOWN인데 알림은 영영 안 나가는 문제(다음 실패 땐 이미 DOWN이라 다시 만들지도 않음)를 막는다. 앱 여러 대는 `FOR UPDATE SKIP LOCKED`로 나눠 가져간다.

**4. 멱등성은 DB UNIQUE로 보장한다.** Kafka는 "적어도 한 번" 전달이라 같은 메시지가 두 번 올 수 있다. 확인 결과는 `request_id`, 알림은 `event_id`, 열린 장애는 `(monitor_id, is_open)`에 UNIQUE를 걸어, 코드가 실수해도 DB가 두 번째를 거절한다.

**5. 연속 3번 실패 + 내 쪽 끊김 감지.** 네트워크가 한 번 흔들리는 일은 흔해서 한 번 실패로 알리면 거짓 알림이 많다 → 3번 연속(30초 주기면 약 1분)이어야 DOWN, 복구는 1번 성공. 그래도 **Bocho 쪽 인터넷**이 끊기면 모든 모니터가 3번 실패한다 → 10초마다 기준 대상(1.1.1.1 등)도 확인해 모두 2번 연속 실패면 "내 쪽 끊김"으로 보고 판정을 보류한다. 성공은 "실제로 닿았다"는 증거라 보류하지 않는다.

**6. 가상 스레드 + Semaphore.** 확인 하나는 대부분 네트워크를 기다리는 시간이다. 확인마다 가상 스레드 하나를 써서 기다리는 동안 OS 스레드를 붙잡지 않고, `Semaphore(200)`로 동시 확인 수에 상한을 둬 대상이 모두 느려져도 메모리·소켓이 끝없이 늘지 않게 했다. 상한이 차면 워커는 새 지시서를 받지 않고 기다린다(부하 테스트에서 몰릴 때 200에 닿았지만 시작 지연은 1초 안).

**트레이드오프 — 이 규모에 Kafka는 과하다.** 실사용은 모니터 20개 정도라 `@Scheduled` + 스레드 풀 하나로도 충분하다. Kafka는 메모리를 약 580MiB 쓰고(부하 테스트 측정), 토픽·컨슈머 그룹·아웃박스처럼 알아야 할 것이 늘고, 장애 지점도 하나 더 생긴다. 그래도 고른 이유: ① 위 1번의 "일정과 확인 분리"를 프로세스 경계로 강제하고 ② 앱을 여러 대로 늘릴 때 코드 변경 없이 나눠 처리하며 ③ 메시지 유실·중복·순서(키 = monitorId)를 직접 다뤄 보는 것이 이 프로젝트의 학습 목표였기 때문이다.

## 트러블슈팅

| 문제 | 원인 | 해결 | 결과 |
|---|---|---|---|
| **Redis가 멈추면 정지·재개·삭제 API가 60~122초** 걸리고 확인·알림도 멈춤 | Redis 명령 제한 시간이 기본 60초. 커밋 뒤 Redis 정리가 60초씩 기다림, 스케줄 작업 스레드도 1개라 함께 막힘 | 제한 시간 2초, 스케줄 스레드 4개, 실패 로그는 1분에 한 줄 | Redis를 멈춘 채 API **4.0~4.4초**, health 2.1초(503), 알림 발송·중계는 계속 동작 |
| **Bocho 쪽 인터넷이 끊기면 모든 모니터에 거짓 장애 알림** | "대상이 죽었다"와 "내가 못 나간다"를 구분하지 못함 | 기준 대상(1.1.1.1 등)을 10초마다 확인, 모두 2번 연속 실패면 LOST → 실패를 세지 않고 화면에 주황 띠 | 끊고 **17.8초** 뒤 LOST, 그동안 실패 5번 저장·장애 0·알림 0. 복구 2.1초 뒤 OK |
| **장애 중에 디스코드 주소를 넣으면 알림이 영영 안 옴** | 알림은 "상태가 바뀔 때"만 만든다 → 이미 DOWN이면 다시 바뀌지 않음 | 주소를 새로 넣거나 바꾸는 트랜잭션 안에서 "장애 진행 중" 알림 1건 추가(이미 대기 중이면 생략) | 8초 안에 1건, 같은 주소 다시 저장·동시 PUT 2개 → 추가 0건 |
| **컨테이너 안에서 끊김 감지가 절대 LOST가 안 됨**(Docker Desktop) | Docker Desktop(Windows)은 컨테이너가 바깥 주소의 **80·443 포트**로 TCP 접속하면 상대가 없어도 1~2ms 만에 접속을 받아 준다(실측: 없는 주소 `203.0.113.10:80` OPEN, `:9999`는 실패, Windows에서 직접은 실패) → 기준 대상 `1.1.1.1:443`이 늘 성공 | 실사용 compose의 기준 대상을 PING(`1.1.1.1,8.8.8.8`)으로. ICMP는 없는 주소에 정직하게 실패. TCP 모니터는 80·443 대신 HTTP 방식 권장(설치 안내) | 기준 대상 PING으로 OK 판정, 없는 주소 PING은 실패 확인 |
| **Kafka 중계가 막히면 확인 주기 30초가 34초로** 밀림 | 모든 `@Scheduled` 작업이 스레드 1개를 나눠 씀 → 중계가 Kafka를 5초 기다리는 동안 스케줄러도 대기 | 스케줄 스레드 4개 | 같은 상황에서 간격 **30.21~30.36초** |

## 다른 서비스와 비교

CloudWatch Synthetics, UptimeRobot 같은 서비스는 **인터넷 바깥에서** 들어와 확인한다. 공개 웹사이트에는 충분하지만 ① 사내망 안 서버나 "우리 사무실에서 실제로 보이는가"는 확인할 수 없고 ② 확인 주기·모니터 수·알림 방식이 요금제에 묶인다. Bocho는 **감시하고 싶은 쪽(회사 PC)에서** 확인하고, 그 PC의 인터넷이 끊긴 것과 대상의 장애를 구분한다. 다만 PC가 꺼지면 감시도 멈춘다는 점은 외부 서비스보다 약하다([설치 안내의 한계](docs/install-windows.md#7-한계-꼭-알아-두기)). 이미 있는 서비스를 대신하려는 것보다, 일정·분산 처리·멱등성·장애 판정을 직접 설계해 보는 것이 목적이다.

## 실행

### 회사 PC에 24시간 띄우기 (실사용)

Docker Desktop만 있으면 됩니다. 자세한 순서(Docker·절전 설정, 업데이트, 백업, 한계)는 **[docs/install-windows.md](docs/install-windows.md)**.

```powershell
Copy-Item .env.example .env      # 비밀번호 두 줄을 꼭 바꾼다
docker compose -f docker-compose.server.yml up -d --build
Start-Process http://localhost:8080
```

- 로그인 기능이 없으므로 화면·API는 **`127.0.0.1`(이 PC)에서만** 열린다. MySQL·Redis·Kafka는 밖으로 열지 않는다.

### 개발용 실행

인프라만 Docker로 띄우고 앱은 `bootRun`, 화면은 Vite 개발 서버로 따로 띄운다. 사전 준비: Docker Desktop, JDK 21, Node.js 20 이상.

```powershell
Copy-Item .env.example .env        # 처음 한 번
docker compose up -d               # MySQL·Redis·Kafka (Kafka UI까지: docker compose --profile tools up -d)
.\gradlew.bat bootRun              # http://localhost:8080 (API)
```

- API 문서 (Swagger UI): http://localhost:8080/swagger-ui.html · OpenAPI(JSON): `/v3/api-docs` · 상태: `/actuator/health`
- DB 테이블은 앱 시작 시 Flyway(`src/main/resources/db/migration`)가 만든다.
- 테스트(`.\gradlew.bat build`)는 Testcontainers가 컨테이너를 직접 띄우므로 `docker compose`를 켜지 않아도 된다(Docker만 실행 중이면 됨).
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

백엔드(위 `bootRun`, http://localhost:8080)와 `docker compose`가 **먼저 켜져 있어야** 합니다. Node.js 20 이상이 필요합니다(설치 확인: `node -v`).

```powershell
cd frontend
npm.cmd install     # 처음 한 번 (node_modules 폴더가 생김)
npm.cmd run dev     # → 브라우저에서 http://localhost:5173
```

- **`npm`이 아니라 `npm.cmd`로 치는 이유:** Windows PowerShell 5.1은 처음에 스크립트 실행이 막혀 있어서(실행 정책 Restricted) `npm`만 치면 `npm.ps1 파일을 로드할 수 없습니다`(PSSecurityException)로 실패한다. `npm.cmd`는 PC 설정을 바꾸지 않고 바로 된다.
  - (선택) `npm`으로 치고 싶다면 한 번만 `Set-ExecutionPolicy -Scope CurrentUser RemoteSigned`를 실행한다. 내 계정의 PowerShell 설정을 바꾸는 명령이다(내 PC에서 만든 스크립트는 실행 허용, 인터넷에서 받은 스크립트는 서명 필요). 바꾸지 않아도 `npm.cmd`로 모든 명령이 된다.

- 화면(5173)이 `/api` 요청을 백엔드(8080)로 대신 넘겨 주므로(Vite 프록시) 백엔드에 CORS 설정이 없어도 됩니다.
- 끄려면 그 창에서 `Ctrl + C`. 자세한 내용은 [`frontend/README.md`](frontend/README.md).
- 운영(실사용 compose)에서는 화면을 빌드해 스프링이 같이 내보낸다(`Dockerfile`, `SpaWebConfig`). `/monitors/5` 같은 화면 주소로 새로고침해도 `index.html`을 돌려준다.

### 포트

모두 `127.0.0.1`에만 열린다.

| 서비스 | 호스트 포트 | 비고 |
|---|---|---|
| Bocho 앱 | 8080 | 실사용 compose도 8080 (`.env`의 `BOCHO_PORT`로 변경) |
| MySQL | 3307 | 개발용만. 로컬 MySQL(3306)과 충돌하지 않도록 3307 |
| Redis | 6379 | 개발용만 |
| Kafka | 9092 | 개발용만. 컨테이너끼리는 `kafka:29092` |
| Kafka UI | 8089 | 개발용 `--profile tools`일 때만, http://localhost:8089 |
| 화면 (Vite 개발 서버) | 5173 | http://localhost:5173 (`npm.cmd run dev`) |

## 더 보기

- [부하 테스트 결과](docs/load-test.md) · [회사 PC 설치 안내](docs/install-windows.md)
- [학습노트](학습노트/README.md) — 단계별로 무엇을 왜 만들었는지(면접 질문 포함)

## 기능별 동작

### 스케줄러 동작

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

### 워커 동작

워커는 `check.request`를 컨슈머 그룹 `bocho-worker`(컨슈머 3개 = 파티션 3개)로 소비하고, 지시서 1장마다 **가상 스레드** 1개로 HTTP(GET, 응답 코드 범위)·TCP(포트 연결)·PING(OS `ping` 명령)을 확인한 뒤 결과를 `check.result`(키 = monitorId, JSON)에 발행한다. 동시에 최대 200건, 같은 모니터는 차례대로 처리하고, 느린 대상이 있어도 다른 모니터는 기다리지 않는다. 결과 저장·장애 판정은 하지 않는다(5단계). 형식이 깨졌거나 예정 시각보다 60초 넘게 지난 지시서는 건너뛰고, 처리 건수는 10초마다 한 줄로 로그에 남긴다.

- **SSRF 차단**: 기본으로 내부 주소(localhost, 사설·루프백·링크 로컬 IP 등)는 확인하지 않는다. 등록 API는 내부 IP·localhost 직접 입력을 400으로 거절하고, 워커는 DNS로 푼 IP를 검사한 뒤 그 IP로만 접속한다(리다이렉트는 따라가지 않음). 개발할 때만 `.env`의 `BOCHO_ALLOW_PRIVATE_TARGETS=true`로 허용한다.

### 결과처리기 동작

결과처리기는 `check.result`를 컨슈머 그룹 `bocho-processor`(컨슈머 3개)로 **묶음** 소비해 MySQL `check_result`에 INSERT 한 문장으로 저장하고(같은 `requestId`는 한 번만), Redis의 모니터별 연속 실패 횟수로 상태를 판정한다. **연속 3번 실패하면 DOWN**, DOWN 중 성공 1번이면 UP(복구)이며, 상태가 **바뀔 때만** 장애 이력(`incident`)을 열고 닫고 `monitor.status-changed`(키 = monitorId)에 이벤트를 발행한다. 첫 성공(UNKNOWN → UP)은 알리지 않고, `PING_UNAVAILABLE`과 늦게 도착한 결과는 판정에 쓰지 않는다. 이벤트는 상태 변경과 같은 트랜잭션으로 아웃박스 표(`status_event_outbox`)에 저장한 뒤 1초마다 Kafka로 보내므로, Kafka가 잠시 죽어도 사라지지 않는다. 확인 기록은 30일 뒤 매일 새벽 나눠서 삭제하고, 장애 이력은 영구 보관한다. 모니터 조회 응답에는 `lastCheckedAt`(마지막 확인), `statusChangedAt`(상태 변경 시각)이 들어 있다.

### 알림 동작

알림은 `monitor.status-changed`를 컨슈머 그룹 `bocho-notifier`로 받아 `notification` 표(보낼 알림함)에 PENDING으로 넣기만 하고, 발송기가 1초마다 모니터별로 가장 오래된 알림 한 건씩 그 모니터의 디스코드 Webhook(보내는 순간 DB에서 읽음)으로 장애(빨강)·복구(초록, 장애 시간 포함) 카드를 보낸다. 디스코드가 429면 알려 준 시간 뒤에, 5xx·연결 실패·시간 초과면 1·2·4…최대 30초 간격으로 **1시간 동안** 다시 보내고(회사 인터넷이 잠깐 끊겨도 알림이 빠지지 않게), 404 같은 4xx는 바로 포기한다. 끝내 못 보낸 통보는 FAILED로 남기고 `monitor.status-changed.dlq` 토픽에 보관한다. 재시도 상태가 DB에 있어 앱을 재시작해도 이어서 보내고, 한 모니터가 재시도 중이어도 다른 모니터 알림은 바로 나간다. 같은 통보(eventId)는 한 번만 보내고, 앱이 2대여도 보내기 전에 알림을 "맡는" 표시(조건부 UPDATE)를 해서 한 대만 보낸다. 같은 모니터의 복구 알림은 장애 알림이 끝난 뒤에 나간다. 1시간 지난 통보와 Webhook이 없는 모니터는 보내지 않는다(SKIPPED). 알림 문구에는 `@everyone` 같은 멘션이 울리지 않고, Webhook 토큰은 로그·에러 응답·DLQ에 남지 않는다.

### 조회 API 동작

8단계 화면이 쓸 읽기 전용 API다. 대시보드는 모니터 수와 상관없이 SELECT 5번으로 계산하고(N+1 없음) 결과를 Redis에 최대 5초 두되, 상태가 바뀌거나 모니터를 등록·수정·삭제·정지·재개하면 커밋 직후 캐시를 지워 다음 요청부터 바로 새 값이 나온다. Redis가 멈추거나 죽어도 300ms만 기다리고 DB에서 계산해 200으로 답한다(응답 헤더 `X-Cache: HIT/MISS`). 응답 시간 그래프는 원본 기록 대신 구간(24h=5분, 7d=1시간, 30d=6시간) 평균으로 묶어 보낸다. 시각은 모두 `+09:00`, 실패 이유는 코드와 한국어 설명(`TIMEOUT` / `응답 시간 초과`)을 함께 준다. Webhook 주소는 어떤 응답에도 나오지 않는다.

**가동률(시간 기준)** = (감시 시간 − 장애 시간) ÷ 감시 시간. 감시 시간은 기간(24시간·7일·30일)에서 **일시정지한 시간**과 등록 전 시간을 뺀 것이고, 장애 시간은 장애 이력(연속 3번 실패로 DOWN이 된 때부터 복구까지 = 디스코드 장애 알림부터 복구 알림까지) 중 정지와 겹친 부분을 뺀 것이다. 그래서 점검하려고 정지해 둔 시간은 가동률을 깎지 않는다. 예: 24시간 중 1시간 장애 → 95.83%. 소수 둘째 자리에서 **버림**이라 장애가 조금이라도 있으면 100.00이 나오지 않고, 감시한 시간이 없으면(기간 내내 정지) `null`이다. 정지 이력(`monitor_pause`)은 7단계 배포부터 쌓이므로 그 전의 정지 기간은 알 수 없다(배포 때 이미 정지 중이던 모니터는 마지막 수정 시각부터 정지로 기록).

### 화면 동작

React + TypeScript 화면 4개(대시보드 `/`, 모니터 상세 `/monitors/:id`, 등록·수정 `/monitors/new`·`/monitors/:id/edit`, 장애 이력 `/incidents`)가 위 조회 API와 모니터 API만 부른다(백엔드 변경 없음). 대시보드는 10초마다 `GET /api/dashboard`를 다시 부르고(브라우저 탭이 안 보이면 쉼), 서버 캐시가 상태 변경 즉시 지워지므로 백엔드가 DOWN으로 판정한 뒤 **10초 안에** 빨강으로 바뀐다(실측 2회 8.7초·9.3초). 응답 타입은 `frontend/src/api/types.ts` 한 파일에 백엔드 DTO와 같은 모양으로 모아 두었다. 수정 화면의 Webhook은 "변경 안 함(null) / 새 주소 / 삭제(빈 문자열)" 중 고르고, 서버가 준 입력 오류(`fieldErrors`)는 해당 칸 아래에 그대로 보인다. 백엔드가 꺼져 있으면 하얀 화면 대신 "서버에 연결할 수 없습니다"와 다시 시도 버튼이 나온다.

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
4. **모니터에 넣기**: 화면에서 모니터 등록·수정의 **디스코드 Webhook** 칸에 붙여 넣는 것이 가장 쉽습니다. API로 넣으려면(PowerShell):
   ```powershell
   $body = '{"name":"배차 ERP","type":"HTTP","target":"https://erp.example.com/health","intervalSeconds":60,
     "discordWebhookUrl":"https://discord.com/api/webhooks/숫자/긴문자열"}'
   Invoke-RestMethod -Method Post http://localhost:8080/api/monitors -ContentType "application/json; charset=utf-8" `
     -Body ([Text.Encoding]::UTF8.GetBytes($body))
   ```
   - 본문을 `[Text.Encoding]::UTF8.GetBytes(…)`로 넘기는 이유: Windows PowerShell 5.1은 문자열 본문의 한글을 깨뜨려 보낸다. 바이트로 넘기면 한글 이름이 그대로 등록된다.
   - 이미 등록한 모니터는 수정(PUT `/api/monitors/{id}`)으로 넣습니다(PUT은 전체 수정이라 다른 값도 함께 보냄).
   - 응답 화면에서 한글 이름이 `ë°°…`처럼 보여도 저장은 정상이다(5.1이 응답을 읽을 때만 깨짐, 화면·`curl.exe`로는 정상).
   조회 응답에는 주소 대신 `"hasDiscordWebhook":true`, 끝 4자리만 보이는 `discordWebhookMasked`가 나옵니다.
5. **테스트 알림**: 화면의 모니터 상세에서 **테스트 알림** 버튼, 또는 등록한 모니터 id로(PowerShell). 채널에 `🔔 [테스트] 배차 ERP — Bocho 알림 연결 확인`이 오면 끝입니다.
   ```powershell
   Invoke-RestMethod -Method Post http://localhost:8080/api/monitors/1/test-notification
   ```
   | 응답 | 뜻 |
   |---|---|
   | 200 `{"status":"SENT",…}` | 디스코드가 받음 |
   | 400 `NO_WEBHOOK` | 이 모니터에 웹후크가 없음 |
   | 502 `DISCORD_FAILED` (디스코드 응답 코드 401·404) | 웹후크가 지워졌거나 주소가 틀림 → 2~4번 다시 |
