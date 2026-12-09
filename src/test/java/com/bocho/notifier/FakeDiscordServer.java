package com.bocho.notifier;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * 테스트용 가짜 디스코드. 받은 요청을 모두 기록하고, 미리 넣어 둔 응답을 차례로 돌려준다(없으면 204 = 디스코드 성공).
 */
public class FakeDiscordServer implements AutoCloseable {

	private final HttpServer server;

	private final List<Received> received = new CopyOnWriteArrayList<>();

	private final ConcurrentLinkedDeque<Reply> replies = new ConcurrentLinkedDeque<>();

	private final Map<String, Reply> fixed = new java.util.concurrent.ConcurrentHashMap<>();

	public FakeDiscordServer() throws IOException {
		this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		this.server.createContext("/", this::handle);
		this.server.setExecutor(Executors.newFixedThreadPool(4));
		this.server.start();
	}

	public String baseUrl() {
		return "http://127.0.0.1:" + this.server.getAddress().getPort();
	}

	/** 다음 요청들에 돌려줄 응답을 차례로 넣는다 */
	public void reply(int status, String body, Map<String, String> headers) {
		this.replies.add(new Reply(status, body, headers));
	}

	public void reply(int status) {
		reply(status, "", Map.of());
	}

	/** 주소에 pathPart가 들어간 요청에는 (reset 전까지) 항상 이 응답 — 모니터마다 다른 디스코드 상태를 흉내 */
	public void always(String pathPart, int status, String body) {
		this.fixed.put(pathPart, new Reply(status, body, Map.of()));
	}

	public void clearAlways() {
		this.fixed.clear();
	}

	public void reset() {
		this.received.clear();
		this.replies.clear();
		this.fixed.clear();
	}

	/** pathPart가 들어간 주소로 온 요청 */
	public List<Received> receivedFor(String pathPart) {
		return this.received.stream().filter(r -> r.uri().contains(pathPart)).toList();
	}

	public List<Received> received() {
		return new ArrayList<>(this.received);
	}

	/** 요청이 count개 이상 올 때까지 기다린다 */
	public List<Received> await(int count, Duration timeout) throws InterruptedException {
		long deadline = System.nanoTime() + timeout.toNanos();
		while (this.received.size() < count && System.nanoTime() < deadline) {
			Thread.sleep(50);
		}
		return received();
	}

	private void handle(HttpExchange exchange) throws IOException {
		String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
		this.received.add(new Received(exchange.getRequestMethod(), exchange.getRequestURI().toString(), body,
				System.nanoTime()));
		String uri = exchange.getRequestURI().toString();
		Reply reply = this.fixed.entrySet()
			.stream()
			.filter(e -> uri.contains(e.getKey()))
			.map(Map.Entry::getValue)
			.findFirst()
			.orElseGet(this.replies::poll);
		if (reply == null) {
			reply = new Reply(204, "", Map.of());
		}
		reply.headers().forEach((k, v) -> exchange.getResponseHeaders().add(k, v));
		byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
		if (!reply.body().isEmpty()) {
			exchange.getResponseHeaders().add("Content-Type", "application/json");
		}
		exchange.sendResponseHeaders(reply.status(), (bytes.length == 0) ? -1 : bytes.length);
		if (bytes.length > 0) {
			try (OutputStream out = exchange.getResponseBody()) {
				out.write(bytes);
			}
		}
		exchange.close();
	}

	@Override
	public void close() {
		this.server.stop(0);
	}

	public record Received(String method, String uri, String body, long nanoTime) {
	}

	record Reply(int status, String body, Map<String, String> headers) {
	}

}
