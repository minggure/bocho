# Bocho (보초)

등록한 서버 주소를 지켜보다가 장애가 생기면 알림을 보내는 서버 모니터링 서비스 — Java 21 + Spring Boot 백엔드 포트폴리오.

## 기술 스택

| 구분 | 기술 | 상태 |
|---|---|---|
| Language | Java 21 | 적용 |
| Framework | Spring Boot 4.2 (Gradle Kotlin DSL) | 적용 |
| Database | MySQL | 도입 예정 |
| Cache / Lock | Redis | 도입 예정 |
| Messaging | Kafka (KRaft) | 도입 예정 |
| Infra | Docker / docker-compose | 도입 예정 |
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

## 실행

```bash
./gradlew bootRun   # Windows: gradlew.bat bootRun
```

기본 포트: 8080
