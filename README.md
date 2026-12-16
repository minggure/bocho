<div align="center">
  <h1>Bocho (보초)</h1>
  <p><strong>멈추면 먼저 알려 주는 서버 보초</strong></p>
  <p>등록한 서버를 30초~하루 간격으로 확인하고, 연속 3번 실패하면 디스코드로 장애 알림, 살아나면 복구 알림을 보내는 서버 모니터링 서비스</p>

[![CI](https://github.com/minggure/bocho/actions/workflows/ci.yml/badge.svg)](https://github.com/minggure/bocho/actions/workflows/ci.yml)

</div>

## 바로가기

| 구분 | 링크 |
| --- | --- |
| 설치 안내 | [회사 PC에 24시간 띄우기 (Windows·PowerShell)](docs/install-windows.md) |
| 부하 테스트 | [모니터 1,000개 동시 처리 결과](docs/load-test.md) |
| API 문서 | 로컬 실행 후 `http://localhost:8080/swagger-ui/index.html` (Swagger UI) |
| 상세 동작 | [기능별 동작](docs/how-it-works.md) · [디스코드 알림 받기](docs/discord.md) |
| 학습노트 | [단계별로 무엇을 왜 만들었는지 (면접 질문 포함)](학습노트/README.md) |

## 목차

1. [프로젝트 소개](#1-프로젝트-소개)
2. [핵심 기능](#2-핵심-기능)
3. [기술 스택](#3-기술-스택)
4. [아키텍처](#4-아키텍처)
5. [ERD / 데이터 모델](#5-erd--데이터-모델)
6. [API](#6-api)
7. [트러블슈팅 / 기술적 의사결정](#7-트러블슈팅--기술적-의사결정)
8. [테스트](#8-테스트)
9. [실행 방법](#9-실행-방법)
10. [디렉터리 구조](#10-디렉터리-구조)
11. [화면](#11-화면)
12. [다른 서비스와 비교](#12-다른-서비스와-비교)
13. [회고 / 개선 계획](#13-회고--개선-계획)

## 1. 프로젝트 소개

Bocho는 감시할 서버 주소(HTTP·TCP·PING)를 등록해 두면 주기마다 확인하고, 장애와 복구를 디스코드로 알리는 서비스입니다. 회사 PC 한 대에서 `docker compose` 명령 한 번으로 24시간 동작합니다.

### 시작 배경

회사 운영 서버 20여 대를 관리하면서, 서버가 멈추면 사람이 알아채기 전에 먼저 알고 싶었습니다. 그래서 직접 만들었고, 다음 조건을 목표로 했습니다.

- 일시적인 네트워크 흔들림으로 거짓 장애 알림을 보내지 않는다.
- **감시하는 쪽(회사 PC)의 인터넷이 끊긴 것**과 대상 서버의 장애를 구분한다.
- 느린 서버가 있어도 다른 서버의 확인 일정이 밀리지 않는다.
- 앱이 재시작되거나 Kafka·Redis가 잠깐 멈춰도 알림이 사라지거나 두 번 가지 않는다.

### 프로젝트 정보

| 항목 | 내용 |
| --- | --- |
| 유형 | 개인 프로젝트 (설계·백엔드·화면·배포 전체) |
| 개발 기간 | 2026.12.07 ~ 2026.12.15 (git 기록 기준) |
| 백엔드 | Java 21, Spring Boot 4.2 — 스케줄러·워커·결과처리기·알림 발송기를 Kafka로 연결한 한 애플리케이션 |
| 실사용 | 회사 PC에서 회사 운영 서버를 공개 주소로 감시 (로그인 없이 `127.0.0.1` 전용) |
| 진행 방식 | 요구사항 → 구현 → 테스트 3단계 인계 문서(`analysis/handoff/`)로 단계마다 검증 |

### 숫자로 보면

- 모니터 **1,000개**(30초 주기, 느린·응답 없는 대상 20% 섞음)를 10분 돌려 확인 시작 지연 **p95 0.72초·최대 0.93초**, 1,000개 모두 빠짐없이 평균 30.39초 간격으로 확인 → [부하 테스트](docs/load-test.md)
- 테스트 **225개**(Testcontainers로 진짜 MySQL·Redis·Kafka를 띄워서), push마다 GitHub Actions에서 실행
- Redis가 멈췄을 때 API **60~122초 → 4초**, 감시하는 PC의 인터넷이 끊겼을 때 거짓 장애 알림 **0건** → [트러블슈팅](#7-트러블슈팅--기술적-의사결정)

## 2. 핵심 기능

| 기능 | 설명 |
| --- | --- |
| 모니터 등록 | HTTP(응답 코드 범위)·TCP(포트 연결)·PING 방식, 주기 30초~86,400초, 제한 시간 1~30초. 내부 주소(사설·루프백 IP)는 기본 차단(SSRF 방어) |
| 장애·복구 판정 | **연속 3번 실패 → 장애(DOWN)**, 장애 중 **1번 성공 → 복구(UP)**. 상태가 바뀔 때만 장애 이력을 열고 닫음 |
| 디스코드 알림 | 장애(빨강)·복구(초록, 장애 시간 포함) 카드. 실패하면 1시간 동안 재시도, 끝내 실패하면 DLQ 보관. Webhook 토큰은 로그·응답에 남지 않음(끝 4자리만 표시) |
| 내 쪽 인터넷 끊김 감지 | 기준 대상(1.1.1.1 등)도 10초마다 확인해 모두 실패하면 **LOST**로 보고 장애 판정을 보류, 화면에 주황 띠 |
| 늦게 넣은 Webhook | 이미 장애 중인 모니터에 Webhook을 새로 넣으면 "장애 진행 중" 알림 1건 |
| 대시보드·이력 | 10초 자동 새로고침 대시보드, 가동률(24h·7d·30d, 정지 시간 제외), 응답 시간 그래프, 장애 이력·확인 기록 |

```mermaid
flowchart LR
    Reg["모니터 등록"] --> Check["주기마다 확인"]
    Check -->|"연속 3번 실패"| Down["장애 알림 🔴"]
    Down -->|"1번 성공"| Up["복구 알림 🟢 (장애 시간)"]
    Check -.->|"기준 대상도 모두 실패"| Lost["내 쪽 끊김: 판정 보류"]
```

## 3. 기술 스택

| 구분 | 기술 |
| --- | --- |
| 언어 | ![Java 21](https://img.shields.io/badge/Java-21-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white) ![TypeScript](https://img.shields.io/badge/TypeScript-6-3178C6?style=for-the-badge&logo=typescript&logoColor=white) |
| 프레임워크 | ![Spring Boot 4.2](https://img.shields.io/badge/Spring_Boot-4.2-6DB33F?style=for-the-badge&logo=springboot&logoColor=white) ![Spring MVC](https://img.shields.io/badge/Spring_MVC-6DB33F?style=for-the-badge&logo=spring&logoColor=white) |
| 영속성·마이그레이션 | ![Spring Data JPA](https://img.shields.io/badge/Spring_Data_JPA-6DB33F?style=for-the-badge&logo=spring&logoColor=white) ![Spring JDBC](https://img.shields.io/badge/Spring_JDBC-6DB33F?style=for-the-badge&logo=spring&logoColor=white) ![Flyway](https://img.shields.io/badge/Flyway-CC0200?style=for-the-badge&logo=flyway&logoColor=white) |
| 데이터베이스 | ![MySQL 8.4](https://img.shields.io/badge/MySQL-8.4-4479A1?style=for-the-badge&logo=mysql&logoColor=white) ![Redis 8.12](https://img.shields.io/badge/Redis-8.12-FF4438?style=for-the-badge&logo=redis&logoColor=white) |
| 메시징 | ![Kafka 4.4](https://img.shields.io/badge/Apache_Kafka-4.4_(KRaft)-231F20?style=for-the-badge&logo=apachekafka&logoColor=white) |
| HTTP 확인 | ![Apache HttpClient 5](https://img.shields.io/badge/Apache_HttpClient-5-D22128?style=for-the-badge&logo=apache&logoColor=white) |
| 화면 | ![React 19](https://img.shields.io/badge/React-19-61DAFB?style=for-the-badge&logo=react&logoColor=black) ![Vite 8](https://img.shields.io/badge/Vite-8-646CFF?style=for-the-badge&logo=vite&logoColor=white) ![React Router 7](https://img.shields.io/badge/React_Router-7-CA4245?style=for-the-badge&logo=reactrouter&logoColor=white) ![Recharts 3](https://img.shields.io/badge/Recharts-3-22B5BF?style=for-the-badge) |
| 빌드 | ![Gradle 9.9.3](https://img.shields.io/badge/Gradle-9.9.3_(Kotlin_DSL)-02303A?style=for-the-badge&logo=gradle&logoColor=white) ![npm](https://img.shields.io/badge/npm-CB3837?style=for-the-badge&logo=npm&logoColor=white) |
| 테스트 | ![JUnit 5](https://img.shields.io/badge/JUnit_5-25A162?style=for-the-badge&logo=junit5&logoColor=white) ![Testcontainers](https://img.shields.io/badge/Testcontainers-2496ED?style=for-the-badge) ![Vitest 5](https://img.shields.io/badge/Vitest-5-6E9F18?style=for-the-badge&logo=vitest&logoColor=white) |
| 실행·자동화 | ![Docker](https://img.shields.io/badge/Docker-2496ED?style=for-the-badge&logo=docker&logoColor=white) ![Docker Compose](https://img.shields.io/badge/Docker_Compose-2496ED?style=for-the-badge&logo=docker&logoColor=white) ![GitHub Actions](https://img.shields.io/badge/GitHub_Actions-2088FF?style=for-the-badge&logo=githubactions&logoColor=white) |
| API 문서 | ![springdoc-openapi 3.2.1](https://img.shields.io/badge/springdoc--openapi-3.2.1-85EA2D?style=for-the-badge&logo=swagger&logoColor=black) |

- 버전 기준: `build.gradle.kts`(Spring Boot 4.2.0, springdoc 3.2.1), `gradle-wrapper.properties`(Gradle 9.9.3), `frontend/package.json`(React 19.3, TypeScript 6.0, Vite 8.4, React Router 7.18, Recharts 3.11, Vitest 5.1), compose 이미지(MySQL 8.4, Redis 8.12, Kafka 4.4.0)
- 동시성: Java 21 **가상 스레드**(확인 1건 = 가상 스레드 1개) + `Semaphore(200)` 상한

## 4. 아키텍처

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

### 배포 구성 (회사 PC)

```mermaid
flowchart LR
    B["브라우저 (이 PC만)"] -->|"127.0.0.1:8080"| APPC

    subgraph PC["회사 PC — Docker Desktop, restart: unless-stopped"]
        APPC["app 컨테이너<br/>화면(정적 파일) + API + 스케줄러·워커·결과처리·알림<br/>non-root, 메모리 상한 768MiB"]
        M[("mysql")]
        R[("redis")]
        K[("kafka")]
        APPC --- M
        APPC --- R
        APPC --- K
    end

    APPC -->|"HTTP · TCP · PING"| T(("회사 운영 서버<br/>(공개 주소)"))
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

## 5. ERD / 데이터 모델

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

## 6. API

자세한 요청·응답 형식은 Swagger UI(`/swagger-ui/index.html`)에서 확인하고 바로 실행해 볼 수 있습니다. 사용 참고(페이지 크기, 시각 형식)는 [기능별 동작](docs/how-it-works.md#api-사용-참고).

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

## 7. 트러블슈팅 / 기술적 의사결정

### 7.1 Redis가 멈추면 API가 60~122초 걸림

**문제** — 시험으로 Redis를 멈추자 정지·재개·삭제 API가 **60~122초** 걸리고, 확인·알림도 함께 멈췄습니다.

**원인** — Redis 명령 제한 시간이 기본 60초였습니다. DB 커밋 뒤 Redis 일정표를 정리하는 단계가 60초씩 기다렸고, 모든 `@Scheduled` 작업이 스레드 1개를 나눠 써서 함께 막혔습니다.

**해결** — Redis 명령 제한 시간 2초, 스케줄 스레드 4개, 실패 로그는 1분에 한 줄로 줄였습니다.

**결과** — Redis를 멈춘 채 API **4.0~4.4초**, health 2.1초(503). 알림 발송·아웃박스 중계는 계속 동작했습니다.

### 7.2 내 쪽 인터넷이 끊기면 모든 모니터에 거짓 장애 알림

**문제** — 감시하는 PC의 인터넷이 끊기면 모든 모니터가 3번 연속 실패해 장애 알림이 한꺼번에 나갈 수 있었습니다.

**원인** — "대상이 죽었다"와 "내가 못 나간다"를 구분할 정보가 없었습니다.

**해결** — 기준 대상(공용 DNS 등)을 10초마다 확인해 모두 2번 연속 실패하면 **LOST**로 보고, 그동안은 실패를 세지 않고 화면에 주황 띠를 띄웁니다. 성공은 "실제로 닿았다"는 증거라 LOST 중에도 복구 판정에 씁니다.

**결과** — 인터넷을 끊고 **17.8초** 뒤 LOST, 그동안 실패 5번은 기록됐지만 장애 0건·알림 **0건**. 다시 연결하고 2.1초 뒤 OK로 돌아왔습니다.

### 7.3 Docker Desktop이 바깥 80·443 TCP를 가짜로 받아 줌

**문제** — 컨테이너로 옮기자 끊김 감지가 절대 LOST가 되지 않았습니다.

**원인** — Docker Desktop(Windows)은 컨테이너가 바깥 주소의 **80·443 포트**로 TCP 접속하면 상대가 없어도 1~2ms 만에 접속을 받아 줍니다. 실측으로 없는 주소(`203.0.113.10`, 문서용 예약 주소)의 80·443은 OPEN, 22·8080·9999는 실패, Windows에서 직접 접속은 실패했습니다. 기준 대상 `1.1.1.1:443`이 늘 성공한 이유입니다.

**해결** — 실사용 compose의 기준 대상을 PING(`1.1.1.1,8.8.8.8`)으로 바꿨습니다. ICMP는 없는 주소에 정직하게 실패합니다. 웹 서버는 TCP 80·443 대신 HTTP 방식으로 등록하도록 설치 안내에 적었습니다(HTTP 요청은 응답이 없으면 정직하게 시간 초과).

**결과** — 컨테이너 안 PING 기준으로 OK 판정, 없는 주소 PING은 실패. 회사망이 ping을 막는 경우의 확인·조정 방법도 [설치 안내](docs/install-windows.md)에 넣었습니다.

### 7.4 CI에서만 가끔 실패하는 알림 테스트

**문제** — 코드 변경이 없는 커밋에서 GitHub Actions의 알림 테스트 1개(225개 중)가 실패했습니다.

**원인** — 테스트는 알림을 넣은 뒤 "다른 앱이 맡은 중"으로 표시(claim)하는데, 그 사이에 0.1초마다 도는 진짜 발송기가 먼저 맡아 보내 버렸습니다. 제품 결함이 아니라 테스트의 경합이었고, 다시 돌리면 대부분 통과하는 좁은 틈이었습니다.

**해결** — 넣기와 맡기를 **한 트랜잭션**으로 묶었습니다. 커밋 전 행은 다른 연결(발송기)에 보이지 않으므로 틈 자체가 없어집니다. 같은 모양의 테스트 하나도 함께 고쳤습니다.

**결과** — 두 호출 사이에 150ms 대기를 일부러 넣으면 수정 전 **20/20 실패**, 수정 후 **20/20 통과**. main CI 초록.

### 7.5 장애 중에 디스코드 주소를 넣으면 알림이 영영 오지 않음

**문제** — 모니터가 이미 장애 중일 때 Webhook을 처음 넣으면 장애 알림을 받을 방법이 없었습니다.

**원인** — 알림은 "상태가 바뀔 때"만 만듭니다. 이미 DOWN이면 다시 바뀌지 않습니다.

**해결** — Webhook을 새로 넣거나 바꾸는 트랜잭션 안에서 "장애 진행 중" 알림 1건을 추가합니다(이미 보낼 알림이 대기 중이면 생략).

**결과** — 8초 안에 1건. 같은 주소를 다시 저장하거나 PUT 2개를 동시에 보내도 추가 0건.

### 7.6 Kafka 중계가 막히면 30초 주기가 34초로 밀림

**문제** — Kafka가 응답하지 않는 동안 확인 간격이 30초에서 34초로 늘었습니다.

**원인** — 아웃박스 중계가 Kafka를 5초 기다리는 동안, 같은 스케줄 스레드 1개를 쓰는 스케줄러도 기다렸습니다.

**해결** — 스케줄 스레드 4개(7.1과 같은 조치).

**결과** — 같은 상황에서 간격 **30.21~30.36초**.

### 주요 결정

| 결정 | 선택과 이유 |
| --- | --- |
| 스케줄러와 워커 분리 + Kafka | 스케줄러는 지시서만 발행하고 확인은 워커가 함 → 느린 대상이 일정을 밀지 않음(부하 테스트: 빠름·느림·응답 없음 세 그룹 지연 p95 모두 715ms). 워커·결과처리기·알림은 각자 컨슈머 그룹이라 따로 늘릴 수 있고, 결과처리기가 잠깐 멈춰도 결과는 Kafka에 남음 |
| 락 두 가지 | "틀려도 다음 차례에 맞춰지는 조율"(스케줄러 한 대만)은 **Redis 락**(`SET NX EX 30`, 토큰 비교 Lua 해제). "한 번만 일어나야 하는 데이터 변경"(UP→DOWN)은 **DB `FOR UPDATE`**(같은 결과 묶음을 8곳에서 동시에 처리해도 DOWN 통보 1건) |
| 아웃박스 | 상태 변경과 통보 이벤트를 한 트랜잭션으로 저장 → Kafka가 죽어 있어도 "DOWN인데 알림은 영영 없음"이 생기지 않음. 앱 여러 대는 `FOR UPDATE SKIP LOCKED`로 나눠 중계 |
| 3번 실패 / 1번 복구 (비대칭) | 한 번 실패는 흔한 흔들림 → 3번(30초 주기면 약 1분)이어야 장애. 성공은 실제로 닿았다는 증거라 1번이면 복구 |
| 최소 주기 30초 | 30초 × 연속 3번 = 약 1분 안에 장애 판정. 대상 하나에 1분에 2번을 넘지 않는 요청 |
| 알림 맡기는 DB 시계 기준 | 앱 여러 대의 시계가 어긋나도 남이 맡은 알림을 가져가지 않도록 `NOW(6)`를 기준으로 비교(앱 시계 25초 빠른 발송기로 시험) |
| SSRF·DNS 리바인딩 방어 | 확인 시점에 DNS로 푼 IP를 검사하고, HttpClient의 DNS 해석을 **검사한 IP만 돌려주는 리졸버**로 교체 → 검사 뒤 다른 IP로 접속하는 틈 없음. 리다이렉트는 따라가지 않음 |
| 가상 스레드 + Semaphore(200) | 확인 대부분은 네트워크 대기 → 가상 스레드로 OS 스레드를 붙잡지 않고, 상한으로 메모리·소켓 폭주 방지 |

**트레이드오프 — 이 규모에 Kafka는 과합니다.** 실사용은 모니터 20개 정도라 `@Scheduled` + 스레드 풀 하나로도 충분합니다. Kafka는 메모리를 약 580MiB 쓰고(부하 테스트 측정), 토픽·컨슈머 그룹·아웃박스처럼 알아야 할 것과 장애 지점이 늘어납니다. 그래도 고른 이유는 ① 일정과 확인의 분리를 프로세스 경계로 강제하고 ② 앱을 여러 대로 늘릴 때 코드 변경 없이 나눠 처리하며 ③ 메시지 유실·중복·순서(키 = monitorId)를 직접 다뤄 보는 것이 이 프로젝트의 학습 목표였기 때문입니다.

## 8. 테스트

### 테스트 전략

| 종류 | 도구 | 대상 |
| --- | --- | --- |
| 단위 | JUnit 5 | 가동률 계산, PING 출력 판정, 대상 주소 보안 설정, SPA 주소 되돌리기 등 |
| 통합 | Spring Boot Test + **Testcontainers** (진짜 MySQL·Redis·Kafka) | 스케줄러 → 워커 → 결과처리 → 알림 전체 흐름, 중복 메시지·동시 처리, 재시도·DLQ, Redis 장애, 끊김 감지 |
| 가짜 외부 | 테스트용 가짜 디스코드 서버 | 429·5xx·4xx 응답별 재시도, 토큰이 로그에 남지 않는지 |
| 화면 | Vitest | 상대 시각, 가동률 표시, 폼 오류 매핑, Webhook 입력 → 요청 본문 |
| CI | GitHub Actions | push마다 백엔드 `gradlew build`(테스트 225개) ∥ 화면 lint·test·build |

### 부하 테스트 결과 (모니터 1,000개, 10분)

같은 Docker 망 안의 가짜 대상(빠름 80%, 2~3초 느림 10%, 응답 없음 10%)만 썼습니다. 자세한 환경·해석·재실행 방법은 [docs/load-test.md](docs/load-test.md).

| 항목 | 결과 |
| --- | --- |
| 확인 시작 지연 (예정 시각 대비) | 평균 **0.41초**, p95 **0.72초**, 최대 **0.93초** (2만 건) |
| 느린 대상의 영향 | 빠름·느림·응답 없음 세 그룹 p95 모두 **715ms** |
| 확인 간격 | 1,000개 모두 20번씩, 평균 **30.39초**·최대 30.75초, 31초 초과 **0** |
| 워커 동시 진행 | 최대 200 (상한) |
| 앱 CPU·메모리 | CPU 평균 **6.8%**, 메모리 **534MiB** / 상한 768MiB |

### 실행 명령 (PowerShell)

```powershell
.\gradlew.bat build              # 백엔드 빌드 + 테스트 225개 (Docker만 실행 중이면 됨)
cd frontend; npm.cmd ci; npm.cmd run lint; npm.cmd test; npm.cmd run build
```

## 9. 실행 방법

### 회사 PC에 24시간 띄우기 (실사용)

Docker Desktop만 있으면 됩니다. Docker·절전 설정, 업데이트, 백업·복원, 한계는 **[설치 안내](docs/install-windows.md)**.

```powershell
Copy-Item .env.example .env      # 비밀번호 두 줄을 꼭 바꾼다
docker compose -f docker-compose.server.yml up -d --build
Start-Process http://localhost:8080
```

### 개발용 실행

인프라만 Docker로 띄우고 앱은 `bootRun`, 화면은 Vite 개발 서버로 띄웁니다. 사전 준비: Docker Desktop, JDK 21, Node.js 20 이상.

```powershell
Copy-Item .env.example .env        # 처음 한 번
docker compose up -d               # MySQL·Redis·Kafka (Kafka UI까지: docker compose --profile tools up -d)
.\gradlew.bat bootRun              # http://localhost:8080 (API)

cd frontend
npm.cmd install                    # 처음 한 번
npm.cmd run dev                    # http://localhost:5173 (/api는 8080으로 프록시)
```

<details>
<summary>개발 환경 문제 해결 (docker·JAVA_HOME·npm.cmd)</summary>

- API 문서 (Swagger UI): http://localhost:8080/swagger-ui.html · OpenAPI(JSON): `/v3/api-docs` · 상태: `/actuator/health`
- DB 테이블은 앱 시작 시 Flyway(`src/main/resources/db/migration`)가 만든다.
- 테스트(`.\gradlew.bat build`)는 Testcontainers가 컨테이너를 직접 띄우므로 `docker compose`를 켜지 않아도 된다(Docker만 실행 중이면 됨).
- `docker`를 찾을 수 없다고 나오면 그 창에서만 경로를 더한다(Docker Desktop을 사용자 폴더에 설치한 경우):
  ```powershell
  $env:Path += ";$env:LOCALAPPDATA\Programs\DockerDesktop\resources\bin"
  ```
  모든 사용자용으로 설치했다면 `$env:Path += ";C:\Program Files\Docker\Docker\resources\bin"`
- `.\gradlew.bat`가 `JAVA_HOME is not set` 또는 Java 버전 오류를 내면 그 창에서만 JDK 21 경로를 지정하고 다시 실행한다(IntelliJ가 받은 JDK 기준, 다른 곳에 설치했다면 그 경로로):
  ```powershell
  $env:JAVA_HOME = "$env:USERPROFILE\.jdks\openjdk-21.0.2"
  ```
- **`npm`이 아니라 `npm.cmd`로 치는 이유:** Windows PowerShell 5.1은 처음에 스크립트 실행이 막혀 있어서(실행 정책 Restricted) `npm`만 치면 `npm.ps1 파일을 로드할 수 없습니다`(PSSecurityException)로 실패한다. `npm.cmd`는 PC 설정을 바꾸지 않고 바로 된다.
  - (선택) `npm`으로 치고 싶다면 한 번만 `Set-ExecutionPolicy -Scope CurrentUser RemoteSigned`를 실행한다. 내 계정의 PowerShell 설정을 바꾸는 명령이다. 바꾸지 않아도 `npm.cmd`로 모든 명령이 된다.
- 화면(5173)이 `/api` 요청을 백엔드(8080)로 대신 넘겨 주므로(Vite 프록시) 백엔드에 CORS 설정이 없어도 된다. 끄려면 그 창에서 `Ctrl + C`. 자세한 내용은 [`frontend/README.md`](frontend/README.md).

</details>

### 포트

모두 `127.0.0.1`에만 열립니다.

| 서비스 | 호스트 포트 | 비고 |
| --- | --- | --- |
| Bocho 앱 | 8080 | 실사용 compose도 8080 (`.env`의 `BOCHO_PORT`로 변경) |
| MySQL | 3307 | 개발용만. 로컬 MySQL(3306)과 충돌하지 않도록 3307 |
| Redis | 6379 | 개발용만 |
| Kafka | 9092 | 개발용만. 컨테이너끼리는 `kafka:29092` |
| Kafka UI | 8089 | 개발용 `--profile tools`일 때만 |
| 화면 (Vite 개발 서버) | 5173 | `npm.cmd run dev` |

## 10. 디렉터리 구조

```
bocho
├── src/main/java/com/bocho      # 백엔드 (패키지 구조는 4장)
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
├── docker-compose.server.yml    # 회사 PC 24시간용 (앱 포함)
└── .github/workflows/ci.yml     # GitHub Actions
```

## 11. 화면

아래 캡처는 데모용으로 24시간 확인 기록을 넣은 로컬 환경입니다. 디스코드 Webhook은 화면 어디에도 원문이 나오지 않습니다(끝 4자리만).

| 대시보드 — 10초마다 자동 새로고침, 장애 모니터가 맨 위 |
| --- |
| ![대시보드](docs/screenshots/dashboard.png) |

| 모니터 상세 — 가동률 24h·7d·30d, 응답 시간 그래프(빨간 막대 = 실패), 장애 이력·확인 기록 |
| --- |
| ![모니터 상세](docs/screenshots/monitor-detail.png) |

| 모니터 등록 — 방식별 입력 예시, 잘못 넣으면 서버가 알려 준 이유가 칸 아래에 |
| --- |
| ![모니터 등록](docs/screenshots/monitor-form.png) |

| 부하 테스트 중 대시보드 — 모니터 1,000개 |
| --- |
| ![부하 테스트 대시보드](docs/screenshots/loadtest-dashboard.png) |

## 12. 다른 서비스와 비교

CloudWatch Synthetics, UptimeRobot 같은 서비스는 **인터넷 바깥에서** 들어와 확인합니다. 공개 웹사이트에는 충분하지만 ① 사내망 안 서버나 "우리 사무실에서 실제로 보이는가"는 확인할 수 없고 ② 확인 주기·모니터 수·알림 방식이 요금제에 묶입니다.

| 항목 | 외부 감시 서비스 | Bocho |
| --- | --- | --- |
| 확인하는 위치 | 서비스 제공자의 서버 | 감시하고 싶은 쪽(회사 PC) |
| 내 쪽 인터넷 끊김 구분 | 해당 없음 | LOST로 판정 보류 |
| 주기·개수 | 요금제에 따라 | 30초부터, 1,000개 시험 |
| 감시 PC가 꺼지면 | 영향 없음 | **감시도 멈춤** (약점) |

이미 있는 서비스를 대신하려는 것보다, 일정·분산 처리·멱등성·장애 판정을 직접 설계해 보는 것이 목적입니다.

## 13. 회고 / 개선 계획

### 확인한 성과

- 스케줄러와 워커를 Kafka로 나눠, 느린 대상이 섞여도 확인 일정이 밀리지 않는 것을 1,000개 부하 테스트로 수치화했습니다.
- "조율은 Redis 락, 한 번만 일어나야 하는 변경은 DB 잠금·UNIQUE"라는 기준으로 중복 알림·중복 저장을 막았습니다.
- 아웃박스와 DB 알림함으로 Kafka·디스코드·앱 재시작 중에도 알림이 사라지거나 두 번 가지 않게 했습니다.
- 감시하는 쪽의 인터넷 끊김을 구분해 거짓 장애 알림을 없앴고, Docker Desktop의 80·443 동작처럼 환경에서 생기는 함정을 실측으로 찾았습니다.
- 단계마다 요구사항 → 구현 → 테스트 문서를 남기고, 실패한 검증은 원인을 재현한 뒤 고쳤습니다.

### 현재 한계

- 로그인 기능이 없어 화면·API를 `127.0.0.1`(이 PC)에서만 엽니다.
- 감시하는 PC가 꺼지거나 Windows 업데이트로 재부팅되면(로그인 전까지) 감시가 멈춥니다.
- Bocho 자신을 감시하는 장치가 없습니다(Bocho가 멈추면 알림도 없음).
- 감시 대상의 헬스체크가 얕습니다. 대상 서버가 응답만 하면 DB 등 내부 상태가 나빠도 UP으로 봅니다.
- Docker 로그 크기 제한을 두지 않았습니다.

### 개선 계획

- 로그인을 추가해 같은 망의 다른 PC에서도 화면을 열 수 있게 합니다.
- 개인 AWS 계정에 포트폴리오용 데모를 배포합니다(로드맵 9-3).
- 감시 대상 쪽에 DB 연결까지 확인하는 깊은 헬스체크 엔드포인트를 두도록 권장 안내를 추가합니다.
- 외부 무료 감시 서비스로 Bocho 자신의 상태 주소를 감시하는 자기 감시를 둡니다.
