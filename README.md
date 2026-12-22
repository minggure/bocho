<div align="center">
  <img src="docs/assets/bocho-banner.png" alt="Bocho 보초 — 멈추면 먼저 알려 주는 서버 보초" width="720">

[![CI](https://github.com/minggure/bocho/actions/workflows/ci.yml/badge.svg)](https://github.com/minggure/bocho/actions/workflows/ci.yml)

</div>

등록한 서버를 30초~하루 간격으로 확인하다가 **연속 3번 실패하면 디스코드로 장애 알림**, 살아나면 복구 알림(장애 시간 포함)을 보내는 서버 모니터링 서비스입니다. 스케줄러·워커·결과처리기·알림 발송기를 Kafka로 나눠, 느린 서버가 섞여도 확인 일정이 밀리지 않고 알림이 사라지거나 두 번 가지 않게 만들었습니다.

| 모니터 1,000개 확인 시작 지연 | 테스트 | 끊김 감지 시험 중 거짓 장애 알림 |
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
<summary><b>Redis가 멈추니 API 응답이 1분 넘게 걸렸다</b></summary>

장애 상황을 시험하려고 Redis를 꺼 봤더니 모니터를 정지하거나 삭제하는 API가 60~122초씩 걸렸습니다. Redis 응답을 기다리는 시간이 기본 60초로 잡혀 있었기 때문입니다. 예약 작업도 전부 스레드 하나로 돌고 있어서, 하나가 Redis를 기다리면 나머지도 같이 멈췄습니다.

기다리는 시간을 2초로 줄이고 예약 작업 스레드를 4개로 늘렸습니다. 이제 Redis가 응답하지 않아도 API는 4초 정도면 응답하고, 알림도 계속 나갑니다.

</details>

<details>
<summary><b>내 인터넷이 끊기면 서버가 전부 죽었다고 판단할 수 있었다</b></summary>

Bocho가 돌아가는 PC의 인터넷이 끊기면 모든 서버에 접속이 안 됩니다. 이때 Bocho는 멀쩡한 서버까지 전부 장애로 보고 알림을 보낼 수 있었습니다.

그래서 1.1.1.1처럼 거의 죽지 않는 주소를 10초마다 같이 확인하게 했습니다. 이 주소들까지 연속으로 두 번 안 되면 내 인터넷 문제로 보고, 서버 실패 횟수를 세지 않습니다. 확인용 주소가 응답하지 않게 만들어 시험해 보니 약 18초 뒤에 끊김으로 판단했고, 잘못 나간 장애 알림은 없었습니다.

</details>

<details>
<summary><b>Docker로 옮기니 인터넷이 끊겨도 알아챌 수 없었다</b></summary>

위에서 만든 끊김 감지가 컨테이너 안에서는 동작하지 않았습니다. 확인해 보니 Windows의 Docker Desktop에서는 컨테이너가 외부 80·443 포트로 TCP 접속을 하면, 상대가 없어도 접속에 성공한 것으로 나왔습니다. 존재하지 않는 주소로 시험해도 80·443만 성공했습니다.

그래서 끊김을 확인하는 방법을 TCP 접속에서 ping으로 바꿨습니다. 같은 이유로 웹 서버는 TCP 대신 HTTP로 등록하도록 설치 안내에 적었습니다.

</details>

<details>
<summary><b>코드를 안 바꿨는데 GitHub Actions에서 테스트가 실패했다</b></summary>

문서와 주석만 고친 커밋에서 알림 테스트 하나가 실패했습니다. 테스트가 알림을 저장하고 "처리 중"으로 표시하기 직전에, 0.1초마다 도는 발송기가 그 알림을 먼저 보내 버린 것이었습니다.

저장과 표시를 한 트랜잭션으로 묶어서 중간에 끼어들 수 없게 했습니다. 두 작업 사이를 일부러 150ms 벌려서 비교했더니 고치기 전에는 20번 모두 실패했고, 고친 뒤에는 20번 모두 통과했습니다.

</details>

<details>
<summary><b>장애가 난 뒤에 디스코드를 연결하면 알림이 안 왔다</b></summary>

장애 알림은 서버가 장애로 바뀌는 순간에만 만들어집니다. 그래서 이미 장애인 서버에 디스코드 주소를 등록하면 장애 알림을 받을 수 없었습니다.

장애 중에 주소를 등록하거나 바꾸면 "장애 진행 중" 알림을 한 번 보내도록 했습니다. 시험해 보니 8초 안에 도착했고, 같은 주소를 다시 저장해도 알림이 또 가지는 않았습니다.

</details>

<details>
<summary><b>상태 변경 메시지가 막히니 30초마다 하던 확인이 34초로 밀렸다</b></summary>

서버 상태가 바뀌면 Kafka로 메시지를 보냅니다. 이 작업과 서버 확인을 예약하는 작업이 스레드 하나를 같이 쓰고 있었습니다. 상태 변경 토픽을 지워서 전송이 실패하게 만들어 보니, 실패할 때까지 5초를 기다리는 동안 다음 확인도 늦어졌습니다.

첫 번째 문제와 같이 스레드를 4개로 늘려 해결했습니다. 같은 상황에서 다시 재 보니 간격이 30.2~30.4초로 돌아왔습니다.

</details>

더 자세한 내용은 [설계 결정 문서](docs/design-decisions.md#트러블슈팅-전문)에 있습니다.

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
