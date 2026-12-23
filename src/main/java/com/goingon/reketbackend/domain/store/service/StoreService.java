package com.goingon.reketbackend.domain.store.service;

import com.goingon.reketbackend.domain.store.dto.request.StoreRequest;
import com.goingon.reketbackend.domain.store.dto.request.StoreSearchRequest;
import com.goingon.reketbackend.domain.store.dto.response.StoreResponse;
import com.goingon.reketbackend.global.response.PageResponse;

import java.util.List;

public interface StoreService {

    StoreResponse register(Long userId, StoreRequest request);

    PageResponse<StoreResponse> getStores(StoreSearchRequest request);

    StoreResponse getStore(Long storeId);

    List<StoreResponse> getMyStores(Long userId);

    /**
     * 삭제 안 된 상점이 있는지. 회원 탈퇴 전 확인용 (상점을 먼저 삭제해야 탈퇴할 수 있다).
     */
    boolean hasStores(Long userId);

    StoreResponse update(Long userId, Long storeId, StoreRequest request);

    void delete(Long userId, Long storeId);

    /**
     * 판매자 권한 검증. 이벤트·상품 등 다른 도메인에서 상점 소유자인지 확인할 때 사용한다.
     * 삭제되었거나 없는 상점이면 STORE_NOT_FOUND(404), 소유자가 아니면 STORE_ACCESS_DENIED(403).
     */
    void validateOwner(Long storeId, Long userId);
}
