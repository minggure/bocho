"""부하 테스트용 가짜 감시 대상 + 가짜 디스코드 (외부 사이트·실제 서버를 쓰지 않으려고).

포트 8000 (감시 대상)
  GET /fast/<번호>            바로 200
  GET /slow/<번호>?ms=2500    ms만큼 기다렸다 200 (느린 서버 흉내)
  GET /hang/<번호>            60초 동안 응답하지 않음 → Bocho 제한 시간(5초)에 걸려 TIMEOUT
  GET /stats                  지금까지 받은 요청 수 (종류별)
포트 8090 (가짜 디스코드)
  POST /api/webhooks/...      204, 받은 수만 센다 (내용은 저장하지 않음)
  GET  /stats                 받은 알림 수
"""
import json
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

counts = {"fast": 0, "slow": 0, "hang": 0, "discord": 0}
lock = threading.Lock()


def count(kind):
    with lock:
        counts[kind] += 1


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *args):  # 요청마다 로그를 찍지 않는다
        pass

    def reply(self, code, body=b"ok", content_type="text/plain"):
        self.send_response(code)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        if body:
            self.wfile.write(body)

    def do_GET(self):
        url = urlparse(self.path)
        kind = url.path.strip("/").split("/")[0]
        if kind == "stats":
            with lock:
                return self.reply(200, json.dumps(counts).encode(), "application/json")
        if kind == "fast":
            count("fast")
            return self.reply(200)
        if kind == "slow":
            count("slow")
            ms = int(parse_qs(url.query).get("ms", ["2500"])[0])
            time.sleep(min(ms, 30000) / 1000)
            return self.reply(200)
        if kind == "hang":
            count("hang")
            time.sleep(60)
            return self.reply(200)
        return self.reply(404, b"not found")

    def do_POST(self):
        length = int(self.headers.get("Content-Length", 0))
        self.rfile.read(length)
        if self.path.startswith("/api/webhooks/"):
            count("discord")
            return self.reply(204, b"")
        return self.reply(404, b"not found")


class Server(ThreadingHTTPServer):
    daemon_threads = True
    request_queue_size = 1024


if __name__ == "__main__":
    for port in (8000, 8090):
        threading.Thread(target=Server(("0.0.0.0", port), Handler).serve_forever, daemon=True).start()
    print("fake target :8000, fake discord :8090", flush=True)
    while True:
        time.sleep(3600)
