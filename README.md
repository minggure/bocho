<div align="center">
  <h1>Bocho (보초)</h1>
  <p><strong>멈추면 먼저 알려 주는 서버 보초</strong></p>

[![CI](https://github.com/minggure/bocho/actions/workflows/ci.yml/badge.svg)](https://github.com/minggure/bocho/actions/workflows/ci.yml)

</div>

등록한 서버를 30초~하루 간격으로 확인하다가 **연속 3번 실패하면 디스코드로 장애 알림**, 살아나면 복구 알림(장애 시간 포함)을 보내는 서버 모니터링 서비스입니다. 스케줄러·워커·결과처리기·알림 발송기를 Kafka로 나눠, 느린 서버가 섞여도 확인 일정이 밀리지 않고 알림이 사라지거나 두 번 가지 않게 만들었습니다.

| 모니터 1,000개 확인 시작 지연 | 테스트 | 인터넷 끊김 때 거짓 장애 알림 |
| :---: | :---: | :---: |
| **p95 0.72초** · 최대 0.93초 | **225개** · push마다 CI | **0건** |

![대시보드](docs/screenshots/dashboard.png)

## 기술 스택

| 구분 | 기술 |
| --- | --- |
| 백엔드 | ![Java 21](https://img.shields.io/badge/Java-21-ED8B00?style=flat-square&logo=openjdk&logoColor=white) ![Spring Boot 4.2](https://img.shields.io/badge/Spring_Boot-4.2-6DB33F?style=flat-square&logo=springboot&logoColor=white) ![JPA·JDBC](https://img.shields.io/badge/JPA·JDBC-6DB33F?style=flat-square&logo=spring&logoColor=white) ![Flyway](https://img.shields.io/badge/Flyway-CC0200?style=flat-square&logo=flyway&logoColor=white) |
| 데이터·메시징 | ![MySQL 8.4](https://img.shields.io/badge/MySQL-8.4-4479A1?style=flat-square&logo=mysql&logoColor=white) ![Redis 8.12](https://img.shields.io/badge/Redis-8.12-FF4438?style=flat-square&logo=redis&logoColor=white) ![Kafka 4.4](https://img.shields.io/badge/Kafka-4.4_KRaft-231F20?style=flat-square&logo=apachekafka&logoColor=white) |
| 화면 | ![React 19](https://img.shields.io/badge/React-19-61DAFB?style=flat-square&logo=react&logoColor=black) ![TypeScript 6](https://img.shields.io/badge/TypeScript-6-3178C6?style=flat-square&logo=typescript&logoColor=white) ![Vite 8](https://img.shields.io/badge/Vite-8-646CFF?style=flat-square&logo=vite&logoColor=white) ![Recharts 3](https://img.shields.io/badge/Recharts-3-22B5BF?style=flat-square) |
| 테스트·배포 | ![JUnit 5](https://img.shields.io/badge/JUnit_5-25A162?style=flat-square&logo=junit5&logoColor=white) ![Testcontainers](https://img.shields.io/badge/Testcontainers-2496ED?style=flat-square) ![Vitest 5](https://img.shields.io/badge/Vitest-5-6E9F18?style=flat-square&logo=vitest&logoColor=white) ![Docker Compose](https://img.shields.io/badge/Docker_Compose-2496ED?style=flat-square&logo=docker&logoColor=white) ![GitHub Actions](https://img.shields.io/badge/GitHub_Actions-2088FF?style=flat-square&logo=githubactions&logoColor=white) |

정확한 버전과 개발 환경은 [개발·테스트 안내](docs/development.md).

## 아키텍처

```mermaid
flowchart LR
    SCH["스케줄러<br/>Redis 일정표 · 락"] --> T1[["check.request"]] --> WK["워커<br/>가상 스레드"]
    WK -->|HTTP · TCP · PING| TGT(("감시 대상"))
    WK --> T2[["check.result"]] --> PR["결과처리기<br/>3번 실패 판정"]
    PR --> DB[("MySQL<br/>장애 이력 · 아웃박스")]
    PR -->|상태가 바뀔 때만| T3[["monitor.status-changed"]] --> NT["알림 발송기<br/>재시도 · DLQ"]
    NT --> DC["Discord"]
    FE["React 대시보드"] -->|REST| API["API"] --> DB
```

1. **스케줄러**가 Redis 일정표에서 예정 시각이 된 모니터를 꺼내 `check.request`에 보냅니다. 앱이 여러 대여도 Redis 락으로 한 대만 돕니다.
2. **워커**가 지시서마다 가상 스레드로 대상을 확인합니다. 확인은 워커가 하므로 느린 대상이 일정을 밀지 않습니다.
3. **결과처리기**가 연속 실패 수로 판정하고, 상태가 바뀌면 장애 이력과 통보 이벤트를 한 트랜잭션으로 저장합니다(아웃박스).
4. **알림 발송기**가 DB 알림함에서 디스코드로 보내고, 실패하면 1시간 동안 재시도합니다.

ERD·Redis 키·API·패키지 구조는 [아키텍처 문서](docs/architecture.md).

## 핵심 설계

- **락 두 가지** — 스케줄러 한 대만 돌게 하는 조율은 Redis 락(`SET NX EX`, 토큰 비교 Lua 해제), 한 번만 일어나야 하는 상태 변경은 DB `FOR UPDATE`와 UNIQUE로.
- **가상 스레드 + Semaphore(200)** — 확인 대부분은 네트워크 대기라 가상 스레드로 처리하고, 동시 확인 수에 상한을 둬 대상이 모두 느려져도 폭주하지 않게.
- **3번 실패 / 1번 복구** — 한 번의 흔들림으로 거짓 알림을 보내지 않고, 성공은 실제로 닿았다는 증거라 바로 복구.
- **내 쪽 끊김 감지** — 기준 대상까지 모두 실패하면 감시하는 쪽 인터넷 문제(LOST)로 보고 판정을 보류.
- **아웃박스 + 알림함 재시도** — Kafka·디스코드·앱 재시작 중에도 알림이 사라지지 않고, `event_id` UNIQUE로 두 번 가지 않게.

이유와 트레이드오프(이 규모에 Kafka가 과한 점 포함)는 [설계 결정 문서](docs/design-decisions.md).

## 트러블슈팅

<details>
<summary><b>Redis가 멈추면 API가 60~122초 → 4초</b></summary>

- **원인**: Redis 명령 제한 시간이 기본 60초였고, 모든 `@Scheduled` 작업이 스레드 1개를 나눠 써서 함께 막혔습니다.
- **해결**: 명령 제한 시간 2초, 스케줄 스레드 4개, 실패 로그는 1분에 한 줄.
- **결과**: Redis를 멈춘 채 API 4.0~4.4초, health 2.1초(503). 알림 발송·아웃박스 중계는 계속 동작.

</details>

<details>
<summary><b>감시하는 쪽 인터넷이 끊기면 거짓 장애 알림 → 0건</b></summary>

- **원인**: "대상이 죽었다"와 "내가 못 나간다"를 구분할 정보가 없었습니다.
- **해결**: 기준 대상을 10초마다 확인해 모두 2번 연속 실패하면 LOST로 보고 실패를 세지 않음, 화면에 주황 띠.
- **결과**: 끊고 17.8초 뒤 LOST, 그동안 장애·알림 0건. 다시 연결 2.1초 뒤 정상.

</details>

<details>
<summary><b>컨테이너에서 끊김 감지가 동작하지 않음 → Docker Desktop의 80·443 동작을 실측으로 발견</b></summary>

- **원인**: Docker Desktop(Windows)은 컨테이너가 바깥 80·443 포트로 TCP 접속하면 상대가 없어도 접속을 받아 줍니다. 없는 주소(`203.0.113.10`)의 80·443은 OPEN, 다른 포트는 실패.
- **해결**: 기준 대상을 PING(`1.1.1.1,8.8.8.8`)으로. 웹 서버는 TCP 대신 HTTP 방식으로 등록하도록 안내.
- **결과**: 컨테이너 안에서 정상 판정, 없는 주소 PING은 정직하게 실패.

</details>

<details>
<summary><b>CI에서만 가끔 실패하던 테스트 → 틈을 넓혀도 20/20 통과</b></summary>

- **원인**: 테스트가 알림을 넣고 "맡은 중"으로 표시하는 사이에 0.1초마다 도는 진짜 발송기가 먼저 보내는 경합.
- **해결**: 넣기와 맡기를 한 트랜잭션으로 묶어 커밋 전에는 발송기에 보이지 않게.
- **결과**: 150ms 틈을 일부러 넣으면 수정 전 20/20 실패, 수정 후 20/20 통과.

</details>

<details>
<summary><b>장애 중에 Webhook을 넣으면 알림이 영영 오지 않음 → 8초 안에 1건</b></summary>

- **원인**: 알림은 상태가 바뀔 때만 만드는데, 이미 장애 중이면 상태가 다시 바뀌지 않습니다.
- **해결**: Webhook을 새로 넣거나 바꾸는 트랜잭션 안에서 "장애 진행 중" 알림 1건 추가(대기 중이면 생략).
- **결과**: 8초 안에 1건, 같은 주소 재저장·동시 PUT 2개는 추가 0건.

</details>

<details>
<summary><b>Kafka 중계가 막히면 30초 주기가 34초 → 30.2~30.4초</b></summary>

- **원인**: 아웃박스 중계가 Kafka를 5초 기다리는 동안 같은 스케줄 스레드를 쓰는 스케줄러도 기다림.
- **해결**: 스케줄 스레드 4개.
- **결과**: 같은 상황에서 간격 30.21~30.36초.

</details>

전문(문제·원인·해결·결과)은 [설계 결정 문서](docs/design-decisions.md#트러블슈팅-전문).

## 테스트·성능

| 항목 | 결과 |
| --- | --- |
| 통합 테스트 | 225개, Testcontainers로 진짜 MySQL·Redis·Kafka를 띄워서 push마다 GitHub Actions |
| 모니터 1,000개, 30초 주기, 10분 | 확인 시작 지연 평균 0.41초 · p95 0.72초 · 최대 0.93초 |
| 느린·응답 없는 대상 20% 섞음 | 빠름·느림·응답 없음 세 그룹 p95 모두 715ms |
| 확인 간격 | 1,000개 모두 20번씩, 평균 30.39초, 31초 초과 0 |
| 앱 자원 | CPU 평균 6.8%, 메모리 534MiB |

환경과 재실행 방법은 [부하 테스트 문서](docs/load-test.md).

## 실행

Docker만 있으면 됩니다.

```powershell
Copy-Item .env.example .env      # 비밀번호 두 줄을 바꾼다
docker compose -f docker-compose.server.yml up -d --build
Start-Process http://localhost:8080
```

자세한 순서는 [설치 안내](docs/install-windows.md), 개발용 실행·포트·테스트 명령은 [개발·테스트 안내](docs/development.md).

## 더 보기

- [아키텍처와 데이터 모델](docs/architecture.md) — 상세 흐름, ERD, Redis 키, API, 패키지·디렉터리 구조
- [설계 결정과 회고](docs/design-decisions.md) — 트러블슈팅 전문, 주요 결정, 다른 서비스 비교, 한계와 개선 계획
- [개발·테스트 안내](docs/development.md) — 버전, 테스트 전략, 개발용 실행, 포트, 화면 캡처
- [기능별 동작](docs/how-it-works.md) · [디스코드 알림 받기](docs/discord.md) · [부하 테스트](docs/load-test.md) · [설치 안내](docs/install-windows.md)
- [학습노트](학습노트/README.md) — 단계별로 무엇을 왜 만들었는지(면접 질문 포함)
