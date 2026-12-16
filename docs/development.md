# Bocho 개발·테스트 안내

> README에서 옮긴 상세 문서다. 요약은 [README](../README.md). 설치는 [설치 안내](install-windows.md).

## 기술 스택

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

## 테스트

### 테스트 전략

| 종류 | 도구 | 대상 |
| --- | --- | --- |
| 단위 | JUnit 5 | 가동률 계산, PING 출력 판정, 대상 주소 보안 설정, SPA 주소 되돌리기 등 |
| 통합 | Spring Boot Test + **Testcontainers** (진짜 MySQL·Redis·Kafka) | 스케줄러 → 워커 → 결과처리 → 알림 전체 흐름, 중복 메시지·동시 처리, 재시도·DLQ, Redis 장애, 끊김 감지 |
| 가짜 외부 | 테스트용 가짜 디스코드 서버 | 429·5xx·4xx 응답별 재시도, 토큰이 로그에 남지 않는지 |
| 화면 | Vitest | 상대 시각, 가동률 표시, 폼 오류 매핑, Webhook 입력 → 요청 본문 |
| CI | GitHub Actions | push마다 백엔드 `gradlew build`(테스트 225개) ∥ 화면 lint·test·build |

### 부하 테스트 결과 (모니터 1,000개, 10분)

같은 Docker 망 안의 가짜 대상(빠름 80%, 2~3초 느림 10%, 응답 없음 10%)만 썼습니다. 자세한 환경·해석·재실행 방법은 [docs/load-test.md](load-test.md).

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

## 실행 방법

### Docker Compose로 전체 실행

Docker Desktop만 있으면 됩니다. Docker·절전 설정, 업데이트, 백업·복원, 한계는 **[설치 안내](install-windows.md)**.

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
- 화면(5173)이 `/api` 요청을 백엔드(8080)로 대신 넘겨 주므로(Vite 프록시) 백엔드에 CORS 설정이 없어도 된다. 끄려면 그 창에서 `Ctrl + C`. 자세한 내용은 [`frontend/README.md`](../frontend/README.md).

</details>

### 포트

모두 `127.0.0.1`에만 열립니다.

| 서비스 | 호스트 포트 | 비고 |
| --- | --- | --- |
| Bocho 앱 | 8080 | `docker-compose.server.yml`도 8080 (`.env`의 `BOCHO_PORT`로 변경) |
| MySQL | 3307 | 개발용만. 로컬 MySQL(3306)과 충돌하지 않도록 3307 |
| Redis | 6379 | 개발용만 |
| Kafka | 9092 | 개발용만. 컨테이너끼리는 `kafka:29092` |
| Kafka UI | 8089 | 개발용 `--profile tools`일 때만 |
| 화면 (Vite 개발 서버) | 5173 | `npm.cmd run dev` |

## 화면

아래 캡처는 데모용으로 24시간 확인 기록을 넣은 로컬 환경입니다. 디스코드 Webhook은 화면 어디에도 원문이 나오지 않습니다(끝 4자리만).

| 대시보드 — 10초마다 자동 새로고침, 장애 모니터가 맨 위 |
| --- |
| ![대시보드](screenshots/dashboard.png) |

| 모니터 상세 — 가동률 24h·7d·30d, 응답 시간 그래프(빨간 막대 = 실패), 장애 이력·확인 기록 |
| --- |
| ![모니터 상세](screenshots/monitor-detail.png) |

| 모니터 등록 — 방식별 입력 예시, 잘못 넣으면 서버가 알려 준 이유가 칸 아래에 |
| --- |
| ![모니터 등록](screenshots/monitor-form.png) |

| 부하 테스트 중 대시보드 — 모니터 1,000개 |
| --- |
| ![부하 테스트 대시보드](screenshots/loadtest-dashboard.png) |
