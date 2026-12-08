package com.bocho.monitor.validation;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Pattern;

import com.bocho.monitor.MonitorType;

/**
 * 방식별 target 형식 검사. DNS 조회나 접속은 하지 않고 문자열 형식만 본다.
 */
final class TargetFormat {

	/** 호스트명 라벨: 영문·숫자·하이픈, 하이픈으로 시작/끝 불가, 63자 이하 */
	private static final Pattern HOSTNAME = Pattern
		.compile("^(?=.{1,253}$)([A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)(\\.[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$");

	private static final Pattern NUMERIC_DOTTED = Pattern.compile("^[0-9.]+$");

	private static final Pattern IPV4 = Pattern
		.compile("^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$");

	/** IPv6 문자열 대략 검사 (16진수와 콜론, IPv4 꼬리 허용). 최종 확인은 isIpv6Literal */
	private static final Pattern IPV6_CHARS = Pattern.compile("^[0-9A-Fa-f:.]+$");

	private static final Pattern PORT = Pattern.compile("^\\d{1,5}$");

	private TargetFormat() {
	}

	/** @return 오류 메시지, 올바르면 null */
	static String validate(MonitorType type, String target) {
		return switch (type) {
			case HTTP -> isHttpUrl(target) ? null
					: "http:// 또는 https://로 시작하는 올바른 URL이어야 합니다. (예: https://myblog.com/health)";
			case TCP -> isHostAndPort(target) ? null : "호스트:포트 형식이어야 합니다. 포트는 1~65535 (예: db.myserver.com:5432)";
			case PING -> isHost(target) ? null : "호스트명 또는 IP만 입력해야 합니다. 포트·경로 없이 (예: 8.8.8.8)";
		};
	}

	static boolean isHttpUrl(String value) {
		try {
			URI uri = new URI(value);
			String scheme = uri.getScheme();
			if (scheme == null) {
				return false;
			}
			scheme = scheme.toLowerCase(Locale.ROOT);
			if (!scheme.equals("http") && !scheme.equals("https")) {
				return false;
			}
			String host = uri.getHost();
			if (host == null) {
				return false;
			}
			if (uri.getRawUserInfo() != null) {
				return false;
			}
			boolean hostOk = (host.startsWith("[") && host.endsWith("]"))
					? isIpv6Literal(host.substring(1, host.length() - 1)) : isHost(host);
			return hostOk && (uri.getPort() == -1 || isPort(uri.getPort()));
		}
		catch (URISyntaxException ex) {
			return false;
		}
	}

	/** host:port 또는 [IPv6]:port */
	static boolean isHostAndPort(String value) {
		String host;
		String port;
		if (value.startsWith("[")) {
			int close = value.indexOf("]:");
			if (close < 0) {
				return false;
			}
			if (!isIpv6Literal(value.substring(1, close))) {
				return false;
			}
			port = value.substring(close + 2);
			host = null;
		}
		else {
			int colon = value.lastIndexOf(':');
			if (colon <= 0) {
				return false;
			}
			host = value.substring(0, colon);
			port = value.substring(colon + 1);
		}
		if (!PORT.matcher(port).matches() || !isPort(Integer.parseInt(port))) {
			return false;
		}
		return host == null || isHost(host);
	}

	/** 호스트명, IPv4, IPv6 (포트·경로 없음) */
	static boolean isHost(String value) {
		if (value.contains(":")) {
			return isIpv6Literal(value);
		}
		if (NUMERIC_DOTTED.matcher(value).matches()) {
			return IPV4.matcher(value).matches();
		}
		return HOSTNAME.matcher(value).matches();
	}

	private static boolean isIpv6Literal(String value) {
		if (!value.contains(":") || !IPV6_CHARS.matcher(value).matches()) {
			return false;
		}
		try {
			// 문자 검사를 통과한 리터럴이라 DNS 조회 없이 파싱만 한다
			return java.net.InetAddress.getByName(value) instanceof java.net.Inet6Address;
		}
		catch (java.net.UnknownHostException ex) {
			return false;
		}
	}

	private static boolean isPort(int port) {
		return port >= 1 && port <= 65535;
	}

}
