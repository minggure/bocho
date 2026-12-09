package com.bocho.common.net;

import java.net.InetAddress;

import org.springframework.stereotype.Component;

/**
 * 내부 주소를 막을지 결정한다. 설정 {@code bocho.security.allow-private-targets=true}면 모두 허용.
 * <ul>
 * <li>워커: DNS로 푼 IP마다 {@link #isBlocked(InetAddress)} → 하나라도 막히면 접속하지 않는다</li>
 * <li>등록 API: 대상에 IP나 localhost를 직접 적었을 때 {@link #isBlockedLiteral(String)} → 400</li>
 * </ul>
 */
@Component
public class TargetAddressPolicy {

	private final boolean allowPrivateTargets;

	public TargetAddressPolicy(TargetSecurityProperties properties) {
		this.allowPrivateTargets = properties.allowPrivateTargets();
	}

	public boolean isBlocked(InetAddress address) {
		return !this.allowPrivateTargets && InternalAddresses.isInternal(address);
	}

	/**
	 * 등록 시점 검사. DNS는 조회하지 않는다 — 도메인은 확인 시점(워커)에 푼 IP로 검사한다.
	 * @return 내부 IP 리터럴이거나 localhost 이름이면 true
	 */
	public boolean isBlockedLiteral(String host) {
		if (this.allowPrivateTargets) {
			return false;
		}
		if (InternalAddresses.isLocalhostName(host)) {
			return true;
		}
		return InternalAddresses.parseLiteral(host).map(InternalAddresses::isInternal).orElse(false);
	}

}
