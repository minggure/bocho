package com.bocho.config;

import java.io.IOException;
import java.util.List;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

/**
 * 화면(React 빌드 결과)을 스프링이 같이 내보낸다. 운영 이미지(Dockerfile)는 {@code frontend/dist}를
 * {@code classpath:/static/}에 넣어 jar 하나로 만든다. 개발할 때는 static이 비어 있고 Vite(5173)가 화면을 맡는다.
 * <ul>
 * <li>있는 파일(예: {@code /assets/index-xxx.js})은 그 파일을 돌려준다</li>
 * <li>없는 화면 주소(예: {@code /monitors/5})는 {@code index.html}을 돌려준다 → 브라우저의 React가 주소를 보고 화면을 고른다
 * (SPA 주소 되돌리기). 이게 없으면 화면 주소에서 새로고침할 때 404</li>
 * <li>API·actuator·Swagger 주소와 점이 들어간 주소(없는 파일)는 되돌리지 않는다 → 잘못된 API 주소가 화면으로 보이지 않고 404</li>
 * </ul>
 * 스프링 부트 기본 정적 파일 처리({@code spring.web.resources.add-mappings})는 끄고 이 설정 하나만 쓴다.
 */
@Configuration(proxyBeanMethods = false)
public class SpaWebConfig implements WebMvcConfigurer {

	static final String LOCATION = "classpath:/static/";

	/** 되돌리지 않는 주소 (맨 앞 '/' 없이). 이 주소 자체와 그 아래 주소 모두 */
	private static final List<String> NOT_SPA = List.of("api", "actuator", "swagger-ui", "v3/api-docs");

	@Override
	public void addResourceHandlers(ResourceHandlerRegistry registry) {
		registry.addResourceHandler("/**").addResourceLocations(LOCATION).resourceChain(true)
			.addResolver(new SpaFallbackResolver());
	}

	static class SpaFallbackResolver extends PathResourceResolver {

		@Override
		protected Resource getResource(String resourcePath, Resource location) throws IOException {
			Resource requested = location.createRelative(resourcePath);
			if (!resourcePath.isEmpty() && requested.isReadable()) {
				return requested;
			}
			if (!isSpaRoute(resourcePath)) {
				return null;
			}
			Resource index = location.createRelative("index.html");
			return index.isReadable() ? index : null;
		}

		static boolean isSpaRoute(String path) {
			if (NOT_SPA.stream().anyMatch((p) -> path.equals(p) || path.startsWith(p + "/"))) {
				return false;
			}
			String last = path.substring(path.lastIndexOf('/') + 1);
			return !last.contains(".");
		}

	}

}
