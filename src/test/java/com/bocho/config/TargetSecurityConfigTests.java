package com.bocho.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.bocho.common.net.TargetSecurityProperties;

@ExtendWith(OutputCaptureExtension.class)
class TargetSecurityConfigTests {

	@Test
	void warnsOnceWhenPrivateTargetsAllowed(CapturedOutput output) throws Exception {
		new TargetSecurityConfig().privateTargetWarning(new TargetSecurityProperties(true))
			.run(new DefaultApplicationArguments());
		assertThat(output.getAll()).contains("WARN").contains("운영에서는 쓰지 마세요");
	}

	@Test
	void silentByDefault(CapturedOutput output) throws Exception {
		new TargetSecurityConfig().privateTargetWarning(new TargetSecurityProperties(false))
			.run(new DefaultApplicationArguments());
		assertThat(output.getAll()).doesNotContain("운영에서는 쓰지 마세요");
	}

}
