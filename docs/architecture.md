# Bocho 아키텍처와 데이터 모델

> README에서 옮긴 상세 문서다. 요약은 [README](../README.md).

## 아키텍처

```mermaid
flowchart LR
    User(["👤 사용자"]) --> FE["React 대시보드"]
    FE -->|REST API| API

    subgraph APP["Bocho (Spring Boot 한 애플리케이션)"]
        API["API<br/>모니터 등록·조회"]
        SCH["스케줄러<br/>1초마다, Redis 락"]
        WK["워커<br/>가상 스레드 · Semaphore(200)"]
        PR["결과처리기<br/>실패 수 · FOR UPDATE · 아웃박스"]
        NT["알림 발송기<br/>PENDING · 재시도 · DLQ"]
        CN["끊김 감지<br/>10초마다 기준 대상"]
    end

    subgraph KAFKA["Kafka (KRaft, 파티션 3)"]
        T1[["check.request"]]
        T2[["check.result"]]
        T3[["monitor.status-changed"]]
        T4[["….dlq"]]
    end

    SCH --> T1 --> WK
    WK -->|HTTP · TCP · PING| TGT(("감시 대상 서버"))
    WK --> T2 --> PR
    PR -->|"UP ↔ DOWN 바뀔 때만<br/>(아웃박스 → 1초마다 중계)"| T3 --> NT
    NT --> DC["Discord Webhook"]
    NT -.->|끝내 실패| T4

    API <--> DB[("MySQL<br/>모니터 · 확인 기록 · 장애 · 알림함")]
    PR --> DB
    NT <--> DB
    PR <--> RD[("Redis<br/>일정표 · 락 · 실패 수 · 캐시")]
    SCH <--> RD
    CN --> RD
    PR -.->|LOST면 판정 보류| CN
```

1. **스케줄러**가 Redis 일정표(`bocho:schedule`, ZSET)에서 예정 시각이 된 모니터를 꺼내 `check.request`에 발행합니다. 앱이 여러 대여도 Redis 락으로 한 대만 돕니다.
2. **워커**는 지시서마다 가상 스레드로 대상을 확인하고 결과를 `check.result`에 발행합니다. 확인은 워커가 하므로 응답이 5초 걸리는 대상이 있어도 스케줄러는 밀리지 않습니다.
3. **결과처리기**는 결과를 묶음으로 저장하고, Redis의 연속 실패 수로 판정합니다. 상태가 바뀌면 모니터 행을 `FOR UPDATE`로 잠그고 장애 이력과 통보 이벤트(아웃박스)를 **한 트랜잭션**으로 저장합니다.
4. **알림 발송기**는 통보를 DB 알림함(`notification`)에 PENDING으로 넣고, 1초마다 모니터별로 한 건씩 디스코드로 보냅니다. 재시도 상태가 DB에 있어 앱이 재시작해도 이어서 보냅니다.

### 배포 구성 (Docker Compose)

```mermaid
flowchart LR
    B["브라우저 (이 PC만)"] -->|"127.0.0.1:8080"| APPC

    subgraph PC["실행 PC — Docker Desktop, restart: unless-stopped"]
        APPC["app 컨테이너<br/>화면(정적 파일) + API + 스케줄러·워커·결과처리·알림<br/>non-root, 메모리 상한 768MiB"]
        M[("mysql")]
        R[("redis")]
        K[("kafka")]
        APPC --- M
        APPC --- R
        APPC --- K
    end

    APPC -->|"HTTP · TCP · PING"| T(("감시 대상 서버"))
    APPC -->|HTTPS| D["Discord"]
```

- 로그인 기능이 없으므로 앱은 `127.0.0.1`에만 열고, MySQL·Redis·Kafka는 컨테이너끼리만 통신합니다(포트 공개 없음).
- 컨테이너 4개 모두 healthcheck 통과 순서대로 시작하고, Docker가 다시 켜지면 자동으로 올라옵니다(실측: Docker Desktop 재시작 42초 뒤 정상, 데이터 유지).
- 화면은 멀티 스테이지 `Dockerfile`에서 빌드해 스프링이 함께 내보냅니다. `/monitors/5` 같은 화면 주소로 새로고침해도 `index.html`을 돌려줍니다(`SpaWebConfig`).

### 패키지 구조

```
com.bocho
├── monitor        # 모니터 등록·수정·삭제·정지 API, 대상 주소 검증(SSRF)
├── schedule       # Redis 일정표(ZSET)·분산 락, 1초마다 check.request 발행
├── worker         # check.request 소비 → HTTP·TCP·PING 확인(가상 스레드, DNS 고정) → check.result
├── processor      # check.result 묶음 저장, 연속 실패 판정, 장애 이력, 아웃박스 중계, 30일 보관
├── notifier       # 알림함(PENDING)·디스코드 발송·재시도·DLQ, 늦게 넣은 Webhook 알림
├── connectivity   # 기준 대상 확인으로 내 쪽 인터넷 끊김(LOST) 감지
├── query          # 대시보드(Redis 캐시 5초)·가동률·응답 시간 그래프·장애 이력 조회
├── check          # Kafka 메시지(지시서·결과·상태 변경) 형식
├── common         # 오류 응답, 시각(DB 시계), 네트워크 주소 검사, 웹 공통
└── config         # Kafka 토픽, 스케줄 스레드, OpenAPI, SPA 되돌리기 설정
```

## ERD / 데이터 모델

Flyway 마이그레이션(`src/main/resources/db/migration/V1~V5`) 기준입니다.

```mermaid
erDiagram
    monitor ||--o{ check_result : "확인 기록 (30일 보관)"
    monitor ||--o{ incident : "장애 이력 (영구)"
    monitor ||--o{ notification : "알림함"
    monitor ||--o{ monitor_pause : "정지 이력"

    monitor {
        BIGINT id PK
        VARCHAR name
        VARCHAR type "HTTP / TCP / PING"
        VARCHAR target
        INT interval_seconds "30 ~ 86400"
        INT timeout_seconds "1 ~ 30"
        INT expected_status_min "HTTP만"
        INT expected_status_max "HTTP만"
        VARCHAR discord_webhook_url "응답에는 끝 4자리만"
        BOOLEAN enabled "false = 정지"
        VARCHAR status "UNKNOWN / UP / DOWN"
        DATETIME last_checked_at
        DATETIME status_changed_at
    }
    check_result {
        BIGINT id PK
        BIGINT monitor_id FK
        VARCHAR request_id UK "같은 결과 두 번 와도 한 번 저장"
        BOOLEAN success
        INT status_code
        BIGINT response_time_ms
        VARCHAR failure_reason
        DATETIME scheduled_at
        DATETIME checked_at
    }
    incident {
        BIGINT id PK
        BIGINT monitor_id FK
        DATETIME started_at
        DATETIME ended_at
        VARCHAR failure_reason
        TINYINT is_open "UK (monitor_id, is_open): 열린 장애 1개"
    }
    notification {
        BIGINT id PK
        VARCHAR event_id UK "같은 통보 한 번만"
        BIGINT monitor_id FK
        BIGINT incident_id
        VARCHAR kind "DOWN / RECOVERY / TEST"
        VARCHAR status "PENDING / SENT / FAILED / SKIPPED"
        INT attempts
        DATETIME next_attempt_at "다음 재시도"
        DATETIME claimed_until "발송 맡은 기한"
    }
    monitor_pause {
        BIGINT id PK
        BIGINT monitor_id FK
        DATETIME paused_at
        DATETIME resumed_at
        TINYINT is_open "UK: 열린 정지 1개"
    }
    status_event_outbox {
        BIGINT id PK
        VARCHAR event_id
        BIGINT monitor_id "FK 없음: 지워진 모니터도 통보"
        TEXT payload
    }
```

- **멱등성은 DB UNIQUE로**: Kafka는 "적어도 한 번" 전달이라 같은 메시지가 두 번 올 수 있습니다. `request_id`, `event_id`, `(monitor_id, is_open)`에 UNIQUE를 걸어 코드가 실수해도 DB가 두 번째를 거절합니다.
- `is_open`은 `ended_at`이 NULL일 때만 1인 생성 칼럼이라, 끝난 장애는 여러 개여도 열린 장애는 모니터당 1개만 들어갑니다.

| Redis 키 | 자료형 | 용도 |
| --- | --- | --- |
| `bocho:schedule` | ZSET (member = monitorId, score = 다음 확인 시각 ms) | 스케줄러 일정표. 매초 `score ≤ 지금`만 최대 500개 꺼냄 |
| `bocho:lock:scheduler` | STRING (`SET NX EX 30`, 값 = 토큰) | 스케줄러 한 대만 실행. 내 토큰일 때만 Lua로 해제 |
| `bocho:lock:retention` | STRING | 확인 기록 30일 삭제 작업 한 대만 |
| `bocho:fail:{monitorId}` | HASH (`fails`, `last`) | 연속 실패 수와 마지막으로 반영한 확인 시각. Lua 한 번으로 늦게 온 결과는 무시하고 증가·초기화 |
| `bocho:connectivity` | STRING | 끊김 감지 마지막 판정(OK / LOST, 시각) 기록용. 판정 자체는 앱 메모리에 있어 Redis가 멈춰도 동작 |
| `bocho:dashboard` | STRING (JSON, 5초) | 대시보드 캐시. 상태 변경·모니터 변경 커밋 직후 삭제 |

## API

자세한 요청·응답 형식은 Swagger UI(`/swagger-ui/index.html`)에서 확인하고 바로 실행해 볼 수 있습니다. 사용 참고(페이지 크기, 시각 형식)는 [기능별 동작](how-it-works.md#api-사용-참고).

| 메서드 | 경로 | 설명 |
| --- | --- | --- |
| POST | `/api/monitors` | 모니터 등록 |
| GET | `/api/monitors?page=0&size=20` | 모니터 목록 (최신 등록순) |
| GET | `/api/monitors/{id}` | 모니터 상세 |
| PUT | `/api/monitors/{id}` | 모니터 수정 |
| DELETE | `/api/monitors/{id}` | 모니터 삭제 |
| PATCH | `/api/monitors/{id}/pause` · `/resume` | 일시정지 · 재개 |
| POST | `/api/monitors/{id}/test-notification` | 디스코드 테스트 알림 |
| GET | `/api/dashboard` | 상태별 개수, 진행 중 장애, 못 보낸 알림 수 + 모니터별 상태·24시간 가동률 (`X-Cache: HIT/MISS`) |
| GET | `/api/monitors/{id}/uptime` | 가동률 24h / 7d / 30d (장애 횟수·장애 시간·정지 시간) |
| GET | `/api/monitors/{id}/checks?page=&size=&from=&to=&success=` | 확인 기록 (기간·성공/실패 필터) |
| GET | `/api/monitors/{id}/response-times?range=24h` | 응답 시간 그래프 (구간 평균·최대, 실패 수) |
| GET | `/api/monitors/{id}/incidents` · `/api/incidents?status=OPEN` | 모니터별 · 전체 장애 이력 |

- 오류 응답은 `{code, message, fieldErrors}` 형식입니다(예: 404 `MONITOR_NOT_FOUND`, 400 `INVALID_INPUT`, 502 `DISCORD_FAILED`).
- Webhook 주소는 어떤 응답에도 원문이 나오지 않습니다(`hasDiscordWebhook`, 끝 4자리만 보이는 `discordWebhookMasked`).

## 디렉터리 구조

```
bocho
├── src/main/java/com/bocho      # 백엔드 (패키지 구조는 위)
├── src/main/resources
│   ├── application.yml
│   └── db/migration             # Flyway V1~V5
├── src/test                     # JUnit 5 + Testcontainers
├── frontend                     # React 19 + TypeScript (Vite)
│   └── src/{pages,components,api,hooks,lib}
├── loadtest                     # 부하 테스트 도구 (가짜 대상, 등록·측정·정리 스크립트)
├── docs                         # 설치 안내, 부하 테스트, 기능별 동작, 디스코드 안내, 캡처
├── analysis                     # 로드맵, 단계별 인계 문서(요구사항 → 구현 → 테스트)
├── 학습노트                     # 단계별 학습노트와 면접 질문
├── Dockerfile                   # 화면 빌드 → jar 빌드 → JRE 실행 이미지 (멀티 스테이지)
├── docker-compose.yml           # 개발용 인프라
├── docker-compose.server.yml    # 앱까지 포함한 전체 실행용
└── .github/workflows/ci.yml     # GitHub Actions
```
