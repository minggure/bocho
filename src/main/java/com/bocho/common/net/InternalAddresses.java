package com.bocho.common.net;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * "내부 주소" 판별 (SSRF 차단용). 외부 사용자가 등록한 대상으로 우리 서버 안쪽망을 찌르지 못하게 한다.
 * <ul>
 * <li>루프백 127.0.0.0/8, ::1 · 미지정 0.0.0.0, ::</li>
 * <li>사설 10/8, 172.16/12, 192.168/16 · IPv6 고유 로컬 fc00::/7</li>
 * <li>링크 로컬 169.254/16 (클라우드 메타데이터 169.254.169.254 포함), fe80::/10</li>
 * <li>멀티캐스트, 0.0.0.0/8, 100.64/10(통신사 NAT), 192.0.0/24, 198.18/15(장비 시험용), 240/4·브로드캐스트</li>
 * <li>IPv4를 품은 IPv6(::a.b.c.d, 64:ff9b::/96, 2002::/16)는 안쪽 IPv4로 다시 판별</li>
 * </ul>
 */
public final class InternalAddresses {

	private static final Pattern IPV4_LITERAL = Pattern
		.compile("^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$");

	private InternalAddresses() {
	}

	public static boolean isInternal(InetAddress address) {
		if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
				|| address.isSiteLocalAddress() || address.isMulticastAddress()) {
			return true;
		}
		byte[] b = address.getAddress();
		if (address instanceof Inet4Address) {
			int b0 = b[0] & 0xff;
			int b1 = b[1] & 0xff;
			return b0 == 0 // 0.0.0.0/8 "이 네트워크"
					|| (b0 == 100 && (b1 & 0xC0) == 64) // 100.64.0.0/10 통신사 NAT
					|| (b0 == 192 && b1 == 0 && (b[2] & 0xff) == 0) // 192.0.0.0/24
					|| (b0 == 198 && (b1 & 0xFE) == 18) // 198.18.0.0/15
					|| b0 >= 240; // 240.0.0.0/4 예약 + 255.255.255.255
		}
		if ((b[0] & 0xFE) == 0xFC) { // fc00::/7
			return true;
		}
		return embeddedIpv4((Inet6Address) address).map(InternalAddresses::isInternal).orElse(false);
	}

	/**
	 * 문자열이 IP 리터럴이면 DNS 조회 없이 파싱한다. 호스트 이름이면 빈 값.
	 * 대괄호로 감싼 IPv6([::1])도 받는다.
	 */
	public static Optional<InetAddress> parseLiteral(String host) {
		String value = stripBrackets(host);
		if (!IPV4_LITERAL.matcher(value).matches() && !value.contains(":")) {
			return Optional.empty();
		}
		try {
			// IPv4 정규식을 통과했거나 ':'가 있는 값 → 자바가 리터럴로 파싱하고 DNS는 조회하지 않는다
			return Optional.of(InetAddress.getByName(value));
		}
		catch (UnknownHostException ex) {
			return Optional.empty();
		}
	}

	/** localhost 또는 *.localhost 이름 (대부분의 OS가 루프백으로 푼다) */
	public static boolean isLocalhostName(String host) {
		String value = host.toLowerCase(Locale.ROOT);
		return value.equals("localhost") || value.endsWith(".localhost");
	}

	public static String stripBrackets(String host) {
		return (host.startsWith("[") && host.endsWith("]")) ? host.substring(1, host.length() - 1) : host;
	}

	private static Optional<InetAddress> embeddedIpv4(Inet6Address address) {
		byte[] b = address.getAddress();
		byte[] v4 = null;
		if (address.isIPv4CompatibleAddress()) { // ::a.b.c.d
			v4 = Arrays.copyOfRange(b, 12, 16);
		}
		else if (b[0] == 0x00 && b[1] == 0x64 && (b[2] & 0xff) == 0xff && (b[3] & 0xff) == 0x9b
				&& allZero(b, 4, 12)) { // 64:ff9b::/96 (NAT64)
			v4 = Arrays.copyOfRange(b, 12, 16);
		}
		else if (b[0] == 0x20 && b[1] == 0x02) { // 2002::/16 (6to4)
			v4 = Arrays.copyOfRange(b, 2, 6);
		}
		if (v4 == null) {
			return Optional.empty();
		}
		try {
			return Optional.of(InetAddress.getByAddress(v4));
		}
		catch (UnknownHostException ex) {
			return Optional.empty();
		}
	}

	private static boolean allZero(byte[] b, int from, int to) {
		for (int i = from; i < to; i++) {
			if (b[i] != 0) {
				return false;
			}
		}
		return true;
	}

}
