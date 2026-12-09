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
| Frontend | React (Vite) | 도입 예정 |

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

### 포트

| 서비스 | 호스트 포트 | 비고 |
|---|---|---|
| Bocho 앱 | 8080 | |
| MySQL | 3307 | 로컬 MySQL(3306)과 충돌하지 않도록 3307 사용 |
| Redis | 6379 | |
| Kafka | 9092 | 컨테이너끼리는 `kafka:29092` |
| Kafka UI | 8089 | http://localhost:8089 |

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
