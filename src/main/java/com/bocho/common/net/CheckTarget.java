package com.bocho.common.net;

import java.net.URI;

import com.bocho.monitor.MonitorType;

/**
 * 감시 대상 문자열에서 접속할 호스트와 포트를 꺼낸다. 형식은 등록 API에서 이미 검사했다.
 *
 * @param host 호스트 이름 또는 IP (IPv6는 대괄호 없이)
 * @param port 포트. HTTP에서 생략했거나 PING이면 -1
 */
public record CheckTarget(String host, int port) {

	/** @throws IllegalArgumentException 형식이 깨진 대상 */
	public static CheckTarget parse(MonitorType type, String target) {
		return switch (type) {
			case HTTP -> {
				URI uri = URI.create(target);
				if (uri.getHost() == null) {
					throw new IllegalArgumentException("URL에 호스트가 없습니다: " + target);
				}
				yield new CheckTarget(InternalAddresses.stripBrackets(uri.getHost()), uri.getPort());
			}
			case TCP -> {
				int colon = target.lastIndexOf(':');
				if (colon <= 0) {
					throw new IllegalArgumentException("호스트:포트 형식이 아닙니다: " + target);
				}
				yield new CheckTarget(InternalAddresses.stripBrackets(target.substring(0, colon)),
						Integer.parseInt(target.substring(colon + 1)));
			}
			case PING -> new CheckTarget(InternalAddresses.stripBrackets(target), -1);
		};
	}

}
