package com.bocho.common.net;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

import org.springframework.stereotype.Component;

/**
 * 호스트 이름 → IP 목록 (DNS 조회). IP 리터럴은 조회 없이 그대로 돌려준다.
 * 워커는 여기서 받은 IP를 검사하고, 그 IP로만 접속한다. 테스트에서 가짜 DNS로 바꿔 끼울 수 있게 빈으로 둔다.
 */
@Component
public class HostResolver {

	public List<InetAddress> resolve(String host) throws UnknownHostException {
		return List.of(InetAddress.getAllByName(InternalAddresses.stripBrackets(host)));
	}

}
