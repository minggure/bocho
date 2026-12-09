package com.bocho.worker;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;

import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.DefaultClientTlsStrategy;
import org.apache.hc.client5.http.ssl.TlsSocketStrategy;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.util.Timeout;
import org.springframework.stereotype.Component;

import com.bocho.check.message.CheckRequestMessage;
import com.bocho.check.message.FailureReason;
import com.bocho.common.net.CheckTarget;
import com.bocho.common.net.InternalAddresses;
import com.bocho.monitor.MonitorType;

/**
 * HTTP 확인: GET 한 번, 응답 코드가 기대 범위면 UP.
 * <ul>
 * <li>리다이렉트(3xx)를 따라가지 않는다 — 목적지로 내부 주소를 찌르는 우회 차단. 3xx도 코드 그대로 비교</li>
 * <li>접속 IP 고정: HttpClient의 DNS 해석을 "이미 검사한 IP 목록만 돌려주는" {@link PinnedDnsResolver}로 바꿔 끼운다.
 * URL의 호스트 이름은 그대로라 Host 헤더·HTTPS 인증서 검사는 원래 이름으로 된다</li>
 * <li>응답 본문은 읽지 않고 연결째 버린다. 재시도·쿠키·프록시 없음</li>
 * </ul>
 */
@Component
class HttpChecker implements Checker {

	static final String USER_AGENT = "Bocho-Monitor/0.1";

	private final TlsSocketStrategy tlsStrategy = DefaultClientTlsStrategy.createDefault();

	@Override
	public MonitorType type() {
		return MonitorType.HTTP;
	}

	@Override
	public CheckOutcome check(CheckRequestMessage request, CheckTarget target, List<InetAddress> addresses,
			Duration timeout) throws Exception {
		Timeout limit = Timeout.ofMilliseconds(Math.max(1, timeout.toMillis()));
		// 확인마다 연결 관리자를 새로 만든다: 연결을 재사용하지 않고(매번 새 접속 = 실제 상태), 고정 IP도 확인마다 다르기 때문
		PoolingHttpClientConnectionManager connectionManager = PoolingHttpClientConnectionManagerBuilder.create()
			.setDnsResolver(new PinnedDnsResolver(target.host(), addresses))
			.setTlsSocketStrategy(this.tlsStrategy)
			.setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(limit).setSocketTimeout(limit).build())
			.build();
		RequestConfig requestConfig = RequestConfig.custom()
			.setResponseTimeout(limit)
			.setConnectionRequestTimeout(limit)
			.setRedirectsEnabled(false)
			.build();
		try (CloseableHttpClient client = HttpClients.custom()
			.setConnectionManager(connectionManager)
			.setDefaultRequestConfig(requestConfig)
			.disableRedirectHandling()
			.disableAutomaticRetries()
			.disableCookieManagement()
			.disableContentCompression()
			.setUserAgent(USER_AGENT)
			.build(); ClassicHttpResponse response = client.executeOpen(null, new HttpGet(request.target()), null)) {
			int code = response.getCode();
			int min = (request.expectedStatusMin() != null) ? request.expectedStatusMin() : 200;
			int max = (request.expectedStatusMax() != null) ? request.expectedStatusMax() : 299;
			if (code >= min && code <= max) {
				return CheckOutcome.up(code);
			}
			return CheckOutcome.down(FailureReason.UNEXPECTED_STATUS, code,
					"응답 코드 " + code + " (기대 " + min + "~" + max + ")");
		}
	}

	/**
	 * 정해 둔 호스트에 대해서만, 미리 검사한 IP 목록을 돌려준다. 다시 DNS를 조회하지 않으므로
	 * "검사할 때는 공개 IP, 접속할 때는 내부 IP"로 바뀌는 틈(DNS 리바인딩)이 없다.
	 */
	static final class PinnedDnsResolver implements DnsResolver {

		private final String host;

		private final InetAddress[] addresses;

		PinnedDnsResolver(String host, List<InetAddress> addresses) {
			this.host = host;
			this.addresses = addresses.toArray(InetAddress[]::new);
		}

		@Override
		public InetAddress[] resolve(String requested) throws UnknownHostException {
			if (InternalAddresses.stripBrackets(requested).equalsIgnoreCase(this.host)) {
				return this.addresses.clone();
			}
			throw new UnknownHostException("검사하지 않은 호스트로는 접속하지 않습니다: " + requested);
		}

		@Override
		public String resolveCanonicalHostname(String requested) {
			return requested;
		}

	}

}
