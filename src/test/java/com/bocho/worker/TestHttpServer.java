package com.bocho.worker;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * 워커 테스트용 HTTP 서버 (127.0.0.1, 빈 포트). 경로마다 몇 번 불렸는지 센다.
 * <ul>
 * <li>/ok → 200, /error → 500</li>
 * <li>/slow?ms=3000 → 그만큼 기다렸다가 200</li>
 * <li>/redirect → 302 (Location: /target), /target → 200</li>
 * </ul>
 */
class TestHttpServer implements AutoCloseable {

	private final HttpServer server;

	private final Map<String, AtomicInteger> hits = new ConcurrentHashMap<>();

	TestHttpServer() throws IOException {
		this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		this.server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		this.server.createContext("/", this::handle);
		this.server.start();
	}

	int port() {
		return this.server.getAddress().getPort();
	}

	String url(String path) {
		return "http://127.0.0.1:" + port() + path;
	}

	int hits(String path) {
		AtomicInteger count = this.hits.get(path);
		return (count != null) ? count.get() : 0;
	}

	int totalHits() {
		return this.hits.values().stream().mapToInt(AtomicInteger::get).sum();
	}

	private void handle(HttpExchange exchange) throws IOException {
		String path = exchange.getRequestURI().getPath();
		this.hits.computeIfAbsent(path, p -> new AtomicInteger()).incrementAndGet();
		try (exchange) {
			switch (path) {
				case "/ok", "/target" -> exchange.sendResponseHeaders(200, -1);
				case "/error" -> exchange.sendResponseHeaders(500, -1);
				case "/slow" -> {
					String query = exchange.getRequestURI().getQuery();
					long ms = Long.parseLong(query.substring(query.indexOf('=') + 1));
					try {
						Thread.sleep(ms);
					}
					catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
					}
					exchange.sendResponseHeaders(200, -1);
				}
				case "/redirect" -> {
					exchange.getResponseHeaders().add("Location", "/target");
					exchange.sendResponseHeaders(302, -1);
				}
				default -> exchange.sendResponseHeaders(404, -1);
			}
		}
		catch (IOException ex) {
			// 워커가 먼저 끊은 경우 (시간 초과)
		}
	}

	@Override
	public void close() {
		this.server.stop(0);
	}

}
