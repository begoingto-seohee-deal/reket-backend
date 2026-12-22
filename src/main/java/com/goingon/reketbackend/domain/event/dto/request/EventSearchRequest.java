package com.goingon.reketbackend.domain.event.dto.request;

import com.goingon.reketbackend.domain.event.entity.EventStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record EventSearchRequest(
    // 이벤트 제목 검색어
    @Size(max = 150, message = "검색어는 150자 이하여야 합니다.")
    String keyword,

    // 상점 카테고리 필터
    @Positive(message = "카테고리 ID가 올바르지 않습니다.")
    Integer categoryId,

    // 상점 필터 (상점 상세의 이벤트 목록)
    @Positive(message = "상점 ID가 올바르지 않습니다.")
    Long storeId,

    // 판매 상태 필터
    EventStatus status,
    // 페이지 번호
    @Min(value = 1, message = "페이지는 1 이상이어야 합니다.")
    Integer page,

    // 페이지당 조회 개수
    @Min(value = 1, message = "조회 개수는 1 이상이어야 합니다.")
    @Max(value = 100, message = "조회 개수는 100 이하여야 합니다.")
    Integer size,

    // 정렬 기준. 미지정 시 생성 최신순, startAt이면 판매 시작 시각 오름차순
    @Pattern(regexp = "startAt", message = "정렬 기준은 startAt만 지원합니다.")
    String sort

) {
    // 요청값이 없을 경우 기본값 설정
    public EventSearchRequest {
        // 검색어 앞뒤 공백 제거
        keyword = keyword == null ? null : keyword.strip();
        page = page == null ? 1 : page;
        size = size == null ? 20 : size;
        // sort= 처럼 빈 값이면 정렬 미지정으로 보고 기본 정렬(생성 최신순)을 사용한다.
        sort = sort == null || sort.isBlank() ? null : sort;
    }

    // ORDER BY 절은 #{} 바인딩이 불가능하므로 문자열 대신 이 값으로 XML에서 분기한다.
    public boolean sortByStartAt() {
        return "startAt".equals(sort);
    }

    // DB에서 건너뛸 데이터 개수 계산
    //MyBatis는 record에서 매개변수가 없는 메서드를 읽을 수 있는 프로퍼티로 인식.
    public long offset() {
        return (long) (page - 1) * size;
    }
}
