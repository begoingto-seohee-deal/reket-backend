package com.goingon.reketbackend.domain.event.dto.request;

import com.goingon.reketbackend.domain.event.entity.EventStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record EventSearchRequest(
    // 이벤트 제목 검색어
    @Size(max = 150, message = "검색어는 150자 이하여야 합니다.")
    String keyword,

    // 상점 카테고리 필터
    @Positive(message = "카테고리 ID가 올바르지 않습니다.")
    Integer categoryId,

    // 판매 상태 필터
    EventStatus status,
    // 페이지 번호
    @Min(value = 1, message = "페이지는 1 이상이어야 합니다.")
    Integer page,

    // 페이지당 조회 개수
    @Min(value = 1, message = "조회 개수는 1 이상이어야 합니다.")
    @Max(value = 100, message = "조회 개수는 100 이하여야 합니다.")
    Integer size

) {
    // 요청값이 없을 경우 기본값 설정
    public EventSearchRequest {
        // 검색어 앞뒤 공백 제거
        keyword = keyword == null ? null : keyword.strip();
        page = page == null ? 1 : page;
        size = size == null ? 20 : size;
    }

    // DB에서 건너뛸 데이터 개수 계산
    //MyBatis는 record에서 매개변수가 없는 메서드를 읽을 수 있는 프로퍼티로 인식.
    public long offset() {
        return (long) (page - 1) * size;
    }
}
