# Bocho 화면 (frontend)

React 19 + TypeScript + Vite. 백엔드 API(`localhost:8080`)만 부르는 화면이다.

## 실행 (Windows PowerShell)

먼저 프로젝트 루트에서 `docker compose up -d`와 백엔드(`.\gradlew.bat bootRun`)를 켠다(루트 README "실행").
Node.js 20 이상이 필요하다(`node -v`로 확인).

```powershell
cd frontend
npm.cmd install     # 처음 한 번
npm.cmd run dev     # → http://localhost:5173
```

끄려면 `Ctrl + C`. 백엔드가 꺼져 있으면 화면에 "서버에 연결할 수 없습니다"가 나오고, 백엔드를 켜면 자동으로(또는 "다시 시도"로) 돌아온다.

### 자주 막히는 곳

| 증상 | 해결 |
|---|---|
| `npm : 이 시스템에서 스크립트를 실행할 수 없으므로 …\npm.ps1 파일을 로드할 수 없습니다` (PSSecurityException) | Windows PowerShell 5.1의 실행 정책(기본 Restricted) 때문. **`npm` 대신 `npm.cmd`** 로 친다(설정 변경 없음). 선택: 한 번만 `Set-ExecutionPolicy -Scope CurrentUser RemoteSigned`(내 계정 PowerShell 설정 변경)하면 `npm`도 된다 |
| `npm.cmd`를 찾을 수 없음 | Node.js 미설치 또는 PATH에 없음. 설치하거나 그 창에서 `$env:Path += ";C:\Program Files\nodejs"` |
| 화면에 "서버에 연결할 수 없습니다" | 백엔드(8080)가 꺼져 있음. 루트 README "실행"대로 켠 뒤 "다시 시도" |

## 명령

| 명령 (PowerShell) | 하는 일 |
|---|---|
| `npm.cmd run dev` | 개발 서버(5173). 코드를 고치면 화면이 바로 바뀐다 |
| `npm.cmd run build` | 타입 검사(`tsc`) 후 `dist/`에 배포용 파일 생성 |
| `npm.cmd run lint` | ESLint 검사 |
| `npm.cmd test` | Vitest 단위 테스트(상대 시각, 가동률·시간 표시, 폼 → 요청 본문, 오류 응답 처리) |

Git Bash·cmd에서는 `npm`으로 쳐도 된다(실행 정책은 PowerShell에만 있음).

## 구조

```
src/
├── main.tsx            시작점 (라우터·토스트 감싸기)
├── App.tsx             위쪽 메뉴 + 주소 → 화면 연결
├── api/
│   ├── types.ts        백엔드 DTO와 같은 모양의 타입 (여기만 보면 API 모양을 안다)
│   ├── client.ts       fetch 감싸기: 오류 응답 → ApiError, 서버 꺼짐 → "서버에 연결할 수 없습니다"
│   └── monitors.ts     API 한 개 = 함수 한 개
├── hooks/
│   ├── usePolling.ts   N초마다 다시 부르기(탭이 안 보이면 쉼)
│   └── useNow.ts       1초마다 "지금" (N초 전 글자 갱신)
├── lib/                화면과 상관없는 순수 함수 (단위 테스트 대상)
│   ├── time.ts         한국 시각, "3분 전", "2시간 5분"
│   ├── format.ts       가동률·응답 시간 글자, 대시보드 정렬(장애 맨 위)
│   └── form.ts         입력 칸 ↔ 요청 본문, Webhook 3가지 선택, fieldErrors 모으기
├── components/         여러 화면이 같이 쓰는 조각 (상태 배지, 오류 안내, 페이지 넘김, 그래프, 토스트)
├── pages/              화면 4개 (대시보드, 상세, 등록·수정, 장애 이력)
└── styles.css          꾸밈 (UI 라이브러리 없음)
```

## 백엔드와의 약속

- 개발 서버가 `/api/*`를 `http://localhost:8080`으로 넘긴다(`vite.config.ts`의 `server.proxy`). 브라우저는 화면과 API가 같은 주소라고 보므로 CORS 설정이 필요 없다.
- 시각: 조회 API는 `+09:00`이 붙어 오고, 모니터 API(`/api/monitors/{id}`)는 오프셋 없이 한국 시각이 온다 → `lib/time.ts`의 `parseServerTime`이 둘 다 한국 시각으로 읽는다. 화면은 브라우저 시간대와 상관없이 한국 시간으로 보여 준다.
- Webhook 원문은 등록·수정 입력 칸에만 있다. 응답에는 `discordWebhookMasked`(끝 4자리)만 오고, 요청 본문은 콘솔에 찍지 않는다.
- 수정 시 Webhook: "변경 안 함" → `null`(기존 유지), "삭제" → `""`, "새 주소 입력" → 그 주소.
