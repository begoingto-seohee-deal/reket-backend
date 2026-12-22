package com.goingon.reketbackend.domain.allocation.dto.request;

import com.goingon.reketbackend.domain.allocation.entity.AllocationStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * 내 배정 목록 조회 조건. page는 1부터 시작한다.
 */
public record AllocationSearchRequest(
        AllocationStatus status,

        @Min(value = 1, message = "page는 1 이상이어야 합니다.")
        Integer page,

        @Min(value = 1, message = "size는 1 이상이어야 합니다.")
        @Max(value = 100, message = "size는 100 이하여야 합니다.")
        Integer size
) {

    private static final int DEFAULT_PAGE = 1;
    private static final int DEFAULT_SIZE = 20;

    public AllocationSearchRequest {
        page = page == null ? DEFAULT_PAGE : page;
        size = size == null ? DEFAULT_SIZE : size;
    }

    public long offset() {
        return (long) (page - 1) * size;
    }
}
