package com.bocho.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;

/**
 * 화면 주소 되돌리기: 있는 파일은 그대로, 없는 화면 주소는 index.html, API·actuator·Swagger·없는 파일은 404(null).
 */
class SpaWebConfigTests {

	private final SpaWebConfig.SpaFallbackResolver resolver = new SpaWebConfig.SpaFallbackResolver();

	private final Resource location = new ClassPathResource("spa-test/");

	@Test
	void existingFileIsServedAsIs() throws Exception {
		assertThat(resolve("assets/app.js").getFilename()).isEqualTo("app.js");
	}

	@Test
	void screenRoutesFallBackToIndexHtml() throws Exception {
		for (String path : new String[] { "", "monitors/5", "monitors/5/edit", "monitors/new", "incidents",
				"apis", "actuators/x" }) {
			assertThat(resolve(path)).as(path).isNotNull();
			assertThat(resolve(path).getFilename()).as(path).isEqualTo("index.html");
		}
	}

	@Test
	void apiActuatorSwaggerAndMissingFilesAreNotFallenBack() throws Exception {
		for (String path : new String[] { "api", "api/unknown", "api/monitors/999/x", "actuator", "actuator/nope",
				"swagger-ui/nope", "v3/api-docs/x", "favicon.ico", "assets/missing.js" }) {
			assertThat(resolve(path)).as(path).isNull();
		}
	}

	@Test
	void withoutBuiltScreenNothingIsServed() throws Exception {
		Resource empty = new ClassPathResource("no-such-static-dir/");
		assertThat(this.resolver.getResource("monitors/5", empty)).isNull();
	}

	private Resource resolve(String path) throws Exception {
		return this.resolver.getResource(path, this.location);
	}

}
