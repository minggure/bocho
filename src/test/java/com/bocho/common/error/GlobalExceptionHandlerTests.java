package com.bocho.common.error;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 예상하지 못한 예외(500)가 공통 형식으로 나가고 내부 정보가 노출되지 않는지 확인.
 * 스프링 컨텍스트·컨테이너 없이 MockMvc standalone으로 빠르게 실행한다.
 */
class GlobalExceptionHandlerTests {

	/** 테스트 클래스 안의 클래스라 @SpringBootTest의 컴포넌트 스캔에서는 제외된다 */
	@RestController
	static class BoomController {

		@GetMapping("/boom")
		String boom() {
			throw new IllegalStateException("secret-internal-detail");
		}

	}

	@Test
	void unexpectedExceptionReturns500WithoutInternalDetails() throws Exception {
		MockMvc mvc = MockMvcBuilders.standaloneSetup(new BoomController())
			.setControllerAdvice(new GlobalExceptionHandler())
			.build();

		mvc.perform(get("/boom"))
			.andExpect(status().isInternalServerError())
			.andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
			.andExpect(jsonPath("$.message").value("서버 내부 오류가 발생했습니다."))
			.andExpect(content().string(not(containsString("secret-internal-detail"))))
			.andExpect(content().string(not(containsString("IllegalStateException"))))
			.andExpect(content().string(not(containsString("at com.bocho"))));
	}

}
