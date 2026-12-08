package com.bocho.common.web;

import java.util.List;
import java.util.function.Function;

import org.springframework.data.domain.Page;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 페이지 응답. Spring Data {@link Page}를 그대로 직렬화하지 않고 필요한 값만 내보낸다.
 */
@Schema(description = "페이지 응답")
public record PageResponse<T>(
		@Schema(description = "현재 페이지 항목") List<T> content,
		@Schema(description = "페이지 번호 (0부터)", example = "0") int page,
		@Schema(description = "페이지 크기", example = "20") int size,
		@Schema(description = "전체 항목 수", example = "42") long totalElements,
		@Schema(description = "전체 페이지 수", example = "3") int totalPages) {

	public static <E, T> PageResponse<T> of(Page<E> page, Function<E, T> mapper) {
		return new PageResponse<>(page.getContent().stream().map(mapper).toList(), page.getNumber(), page.getSize(),
				page.getTotalElements(), page.getTotalPages());
	}

}
