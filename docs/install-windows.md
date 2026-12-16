# Windows PC에 Bocho를 계속 실행해 두기

Windows PC 한 대에서 Bocho 전체(화면 + API + MySQL·Redis·Kafka)를 **명령 한 번**으로 띄우고, PC를 다시 켜도 저절로 다시 뜨게 하는 안내입니다.
모든 명령은 **PowerShell**에 그대로 붙여 넣으면 됩니다.

> 개발용 실행(인프라만 Docker로 띄우고 `bootRun`·`npm run dev`)은 [개발·테스트 안내의 개발용 실행](development.md#개발용-실행)을 보세요. 이 문서는 앱까지 컨테이너로 실행하는 방법입니다.

## 0. 준비물

- Windows 10/11, 메모리 8GB 이상 권장 (Bocho 전체가 약 1.5GB 사용)
- [Docker Desktop](https://www.docker.com/products/docker-desktop/) 설치 (WSL 2 방식, 설치 중 기본값)
- [Git for Windows](https://git-scm.com/download/win) 설치 (저장소 받기·업데이트용)
- 인터넷: 감시 대상 주소와 디스코드(`discord.com`)에 나갈 수 있어야 합니다.

## 1. Docker Desktop 설정 (한 번만)

1. Docker Desktop → 오른쪽 위 **톱니바퀴(Settings)** → **General** → **Start Docker Desktop when you sign in to your computer** 켜기 → **Apply**.
   - 이게 꺼져 있으면 PC를 다시 켠 뒤 Bocho가 뜨지 않습니다.
2. 메모리(권장 4GB): WSL 2 방식에서는 Docker 화면이 아니라 사용자 폴더의 `.wslconfig` 파일로 정합니다.
   ```powershell
   # 파일이 이미 있으면 덮어쓰지 말고 notepad로 열어 [wsl2] 아래 memory 줄만 고친다
   if (-not (Test-Path "$env:USERPROFILE\.wslconfig")) { "[wsl2]`nmemory=4GB" | Set-Content "$env:USERPROFILE\.wslconfig" }
   notepad "$env:USERPROFILE\.wslconfig"
   wsl --shutdown   # 적용: Docker Desktop이 꺼졌다가 다시 켜진다 (잠시 기다린다)
   ```
   - 확인: `docker info --format "{{.MemTotal}}"` → 약 4,000,000,000 (바이트)

## 2. Windows 절전 끄기 (한 번만)

PC가 잠들면 감시도 멈춥니다. 전원이 연결된 상태에서 절전·최대 절전에 들어가지 않게 합니다.

- 화면: **설정 → 시스템 → 전원(및 배터리) → 화면 및 절전** → "전원 연결 시 다음 시간 후 절전 모드로 전환"을 **안 함**.
- 또는 PowerShell(관리자 권한 없이도 됨):
  ```powershell
  powercfg /change standby-timeout-ac 0     # 절전 안 함
  powercfg /change hibernate-timeout-ac 0   # 최대 절전 안 함
  powercfg /query SCHEME_CURRENT SUB_SLEEP STANDBYIDLE | Select-String "AC"   # 0x00000000 이면 꺼짐
  ```
- 화면(모니터)만 꺼지는 것은 괜찮습니다.

## 3. 설치하고 띄우기

```powershell
# 1) 받을 폴더로 가서 저장소 받기
cd $env:USERPROFILE
git clone https://github.com/minggure/bocho.git
cd bocho

# 2) 설정 파일 만들기 → 비밀번호 두 줄(MYSQL_ROOT_PASSWORD, MYSQL_PASSWORD)을 꼭 바꾸고 저장
Copy-Item .env.example .env
notepad .env

# 3) 빌드하고 띄우기 (처음은 이미지를 만드느라 5~10분, 다음부터는 1분 안팎)
docker compose -f docker-compose.server.yml up -d --build

# 4) 다 떴는지 보기: 4개 모두 healthy가 되면 끝 (앱은 1~2분 걸림)
docker compose -f docker-compose.server.yml ps

# 5) 브라우저 열기
Start-Process http://localhost:8080
```

- `.env`의 다른 값은 그대로 두면 됩니다. 감시 대상이 도메인·공인 주소면 `BOCHO_ALLOW_PRIVATE_TARGETS=false` 그대로입니다.
- **8080을 다른 프로그램이 쓰고 있으면** `.env`에 `BOCHO_PORT=18080`처럼 넣고 3)을 다시 실행 → `http://localhost:18080`.
- 화면은 **이 PC에서만** 열립니다(아래 "보안" 참고). 다른 PC에서는 접속되지 않는 것이 정상입니다.

## 4. 모니터 등록 (권장값)

화면 오른쪽 위 **모니터 등록**에서:

| 칸 | 권장값 |
|---|---|
| 방식 | **HTTP** |
| 대상 | 평소 브라우저로 여는 **공개 주소** (예: 로그인 화면 `https://…/login`) |
| 체크 주기 | **60초 이상** (감시 대상 쪽과 약속한 값을 지킵니다. 30초가 최소) |
| 타임아웃 | 5초 (기본) |
| 디스코드 Webhook | 알림 받을 채널의 웹후크 주소 ([만드는 법](discord.md)) |

> **웹 서버는 TCP가 아니라 HTTP 방식으로 등록하세요.** Docker Desktop(Windows) 안에서는 바깥 주소의 **80·443 포트로 TCP 접속하면 상대가 없어도 성공**합니다(실측). 그래서 TCP 방식으로 `서버:443`을 등록하면 서버가 죽어도 UP으로 보입니다. HTTP 방식은 실제 응답을 받아야 성공이라 이 문제가 없습니다. 다른 포트(예: DB `:5432`)의 TCP 감시는 정상입니다.

등록한 뒤 모니터 상세 화면의 **테스트 알림** 버튼을 눌러 디스코드 채널에 카드가 오는지 확인합니다.

- 3번 연속 실패하면 🔴 장애 알림, 다시 성공하면 🟢 복구 알림(장애 시간 포함)이 옵니다.
- 화면 맨 위에 **주황 띠**("Bocho 서버의 네트워크 연결이 끊긴 것 같습니다")가 보이면 감시 대상이 아니라 **이 PC의 인터넷**이 끊긴 것입니다. 그동안은 장애 판정·알림을 멈추고, 연결이 돌아오면 띠가 저절로 사라집니다. 랜선·와이파이·공유기를 확인하세요.
- **설치 직후부터 인터넷은 되는데 주황 띠가 계속 떠 있으면** 네트워크가 ping(ICMP)을 막는 것일 수 있습니다. 이 compose는 끊김 확인에 `1.1.1.1`·`8.8.8.8`로 ping을 보내는데, 이게 막히면 늘 "끊김"으로 보여 **장애 판정·알림이 계속 보류**됩니다.
  - 확인: `docker exec bocho-server-app ping -c 2 -W 2 1.1.1.1` → `0% packet loss`가 아니라 `100% packet loss`면 ping이 막힌 것
  - 조정: `.env`에 `BOCHO_REFERENCE_TARGETS=1.1.1.1:53,8.8.8.8:53`처럼 **80·443이 아닌** TCP 포트로 바꾸거나(80·443은 Docker Desktop이 가짜로 받아 줘서 끊김을 못 잡음), `BOCHO_REFERENCE_TARGETS=`(빈 값)로 끊김 감지를 끈 뒤 `docker compose -f docker-compose.server.yml up -d`. 53번 포트가 이 네트워크에서 열리는지는 위와 같이 `docker exec bocho-server-app nc -z -w 3 1.1.1.1 53; echo $LASTEXITCODE`(0이면 열림)로 먼저 확인합니다(dev는 바깥 접속을 하지 않아 이 값은 확인 안 함)

## 5. 평소 관리

```powershell
cd $env:USERPROFILE\bocho
$c = "docker-compose.server.yml"

docker compose -f $c ps                       # 상태
docker compose -f $c logs -f --tail 100 app   # 앱 로그 보기 (Ctrl+C로 빠져나옴, 앱은 계속 돎)
docker compose -f $c stop                     # 중지 (다시 켤 때까지 재부팅해도 안 뜸)
docker compose -f $c start                    # 다시 시작

# 업데이트: 새 코드 받기 → 이미지 다시 만들고 바꿔 띄우기 (모니터·이력은 그대로)
git pull
docker compose -f $c up -d --build

# 백업: 모니터·이력 전체를 파일 하나로 (컨테이너 안에서 만든 뒤 꺼내 온다)
docker exec bocho-server-mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysqldump -u root --single-transaction "$MYSQL_DATABASE" > /tmp/backup.sql'
docker cp bocho-server-mysql:/tmp/backup.sql "bocho-backup-$(Get-Date -Format yyyyMMdd).sql"

# 되돌리기(백업 파일 → DB, 지금 데이터는 덮어씀): 파일 이름은 실제 백업 파일로
docker cp .\bocho-backup-20261215.sql bocho-server-mysql:/tmp/restore.sql
docker exec bocho-server-mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -u root "$MYSQL_DATABASE" < /tmp/restore.sql'
docker compose -f $c restart app
```

- 백업을 `docker exec … > 파일`로 바로 받지 않는 이유: Windows PowerShell 5.1의 `>`는 파일을 UTF-16으로 저장해 MySQL이 다시 읽지 못한다.

- 데이터는 Docker 볼륨(`bocho-server_mysql-data` 등)에 있어서 컨테이너를 다시 만들거나 PC를 재부팅해도 남습니다.
- **`docker compose ... down -v`는 쓰지 마세요.** `-v`는 볼륨(모니터·이력)까지 지웁니다.
- 확인 기록은 30일 지나면 자동으로 지워집니다(장애 이력은 남음).

## 6. 보안: 왜 이 PC에서만 열리나

Bocho에는 **로그인 기능이 없습니다.** 화면이 열리면 누구나 모니터를 등록·삭제할 수 있으므로 앱 포트를 `127.0.0.1`(이 PC 자신)에만 열었습니다. MySQL·Redis·Kafka는 아예 밖으로 열지 않고 컨테이너끼리만 통신합니다.
같은 네트워크의 다른 PC에서 보고 싶어도 포트를 `0.0.0.0`으로 바꾸지 마세요(로그인 기능이 생기기 전까지).

## 7. 한계 (꼭 알아 두기)

- **PC가 꺼지면 감시도 멈춥니다.** 정전·강제 종료·절전 중에는 장애가 나도 알림이 오지 않습니다. 그 사이 장애는 기록되지 않습니다.
- **Windows 업데이트로 재부팅되면 누군가 Windows에 로그인해야** Docker Desktop(과 Bocho)이 다시 켜집니다. Docker Desktop은 로그인해야 시작되는 프로그램이기 때문입니다. 재부팅 뒤 로그인하면 Bocho는 자동으로 다시 뜹니다(`restart: unless-stopped`).
  - 업데이트 재부팅 시각은 **설정 → Windows 업데이트 → 고급 옵션 → 사용 시간**으로 근무 시간 밖으로 미룰 수 있습니다.
- 이 PC의 인터넷이 끊기면 주황 띠가 뜨고 알림을 보류합니다(거짓 장애 알림 방지). 끊긴 동안 실제 장애가 나도 연결이 돌아온 뒤에야 판정됩니다.
- 디스코드가 1시간 넘게 장애면 그동안의 알림은 보내지 못하고 남습니다(대시보드 "보내지 못한 알림" 칸).
- 감시 주기는 최소 30초입니다. 그보다 짧은 장애는 놓칠 수 있습니다.

## 8. 문제가 생기면

| 증상 | 확인 |
|---|---|
| `http://localhost:8080`이 안 열림 | `docker compose -f docker-compose.server.yml ps`에서 app이 `healthy`인지. `starting`이면 1~2분 기다림. `unhealthy`면 `logs app` |
| app이 계속 재시작 | 로그에 `Access denied for user` → `.env` 비밀번호를 처음 띄운 뒤 바꾼 경우. DB는 처음 비밀번호로 만들어져 있음 → 원래 비밀번호로 되돌린다 |
| 재부팅 뒤 안 뜸 | Docker Desktop이 켜졌는지(작업 표시줄 고래 아이콘), 1번의 "로그인 시 시작"이 켜졌는지 |
| PING 모니터가 "ping 권한 없음" | `docker-compose.server.yml`의 `sysctls` 줄을 지우지 않았는지 |
| 모든 모니터가 실패 + 주황 띠 | 이 PC의 인터넷 문제 (위 4번) |
| 인터넷은 되는데 주황 띠가 계속 | 네트워크가 ping을 막음 → 위 4번의 확인·조정 |
