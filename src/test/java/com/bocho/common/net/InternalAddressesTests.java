package com.bocho.common.net;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.bocho.monitor.MonitorType;

class InternalAddressesTests {

	@ParameterizedTest
	@ValueSource(strings = { "127.0.0.1", "127.255.0.9", "0.0.0.0", "10.0.0.1", "172.16.0.1", "172.31.255.255",
			"192.168.0.1", "169.254.169.254", "100.64.0.1", "198.18.0.1", "224.0.0.1", "255.255.255.255", "::1", "::",
			"fd00::1", "fc00::1", "fe80::1", "ff02::1", "::ffff:127.0.0.1", "::ffff:10.0.0.1", "::10.0.0.1",
			"64:ff9b::a00:1", "2002:a00:1::1" })
	void internalAddresses(String ip) throws Exception {
		assertThat(InternalAddresses.isInternal(InetAddress.getByName(ip))).as(ip).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "8.8.8.8", "1.1.1.1", "93.184.215.14", "172.32.0.1", "192.169.0.1", "100.128.0.1",
			"2001:4860:4860::8888", "2606:4700:4700::1111" })
	void publicAddresses(String ip) throws Exception {
		assertThat(InternalAddresses.isInternal(InetAddress.getByName(ip))).as(ip).isFalse();
	}

	@ParameterizedTest
	@ValueSource(strings = { "localhost", "LOCALHOST", "app.localhost", "127.0.0.1", "10.1.2.3", "[::1]", "::1",
			"169.254.169.254", "[fd00::1]" })
	void blockedLiteralsWhenPrivateTargetsDisallowed(String host) {
		TargetAddressPolicy policy = new TargetAddressPolicy(new TargetSecurityProperties(false));
		assertThat(policy.isBlockedLiteral(host)).as(host).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "8.8.8.8", "example.com", "internal.example.com", "localhost.example.com", "[2001:db8::1]" })
	void domainsAndPublicIpsPassRegistrationCheck(String host) {
		TargetAddressPolicy policy = new TargetAddressPolicy(new TargetSecurityProperties(false));
		assertThat(policy.isBlockedLiteral(host)).as(host).isFalse();
	}

	@ParameterizedTest
	@ValueSource(strings = { "localhost", "127.0.0.1", "10.1.2.3" })
	void everythingAllowedWhenPrivateTargetsAllowed(String host) throws Exception {
		TargetAddressPolicy policy = new TargetAddressPolicy(new TargetSecurityProperties(true));
		assertThat(policy.isBlockedLiteral(host)).isFalse();
		assertThat(policy.isBlocked(InetAddress.getByName("127.0.0.1"))).isFalse();
	}

	@org.junit.jupiter.api.Test
	void parseTargets() {
		assertThat(CheckTarget.parse(MonitorType.HTTP, "https://example.com:8443/health"))
			.isEqualTo(new CheckTarget("example.com", 8443));
		assertThat(CheckTarget.parse(MonitorType.HTTP, "http://[::1]/")).isEqualTo(new CheckTarget("::1", -1));
		assertThat(CheckTarget.parse(MonitorType.TCP, "db.example.com:5432"))
			.isEqualTo(new CheckTarget("db.example.com", 5432));
		assertThat(CheckTarget.parse(MonitorType.TCP, "[2001:db8::1]:443")).isEqualTo(new CheckTarget("2001:db8::1", 443));
		assertThat(CheckTarget.parse(MonitorType.PING, "8.8.8.8")).isEqualTo(new CheckTarget("8.8.8.8", -1));
	}

}
