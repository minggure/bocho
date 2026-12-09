package com.bocho.common.net;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 감시 대상 보안 설정 ({@code bocho.security.*}).
 *
 * @param allowPrivateTargets 내부 주소(localhost, 사설·루프백 IP 등) 확인을 허용할지. 기본 false = 막음.
 * 개발 환경에서만 {@code .env}의 {@code BOCHO_ALLOW_PRIVATE_TARGETS=true}로 켠다
 */
@ConfigurationProperties("bocho.security")
public record TargetSecurityProperties(@DefaultValue("false") boolean allowPrivateTargets) {

}
