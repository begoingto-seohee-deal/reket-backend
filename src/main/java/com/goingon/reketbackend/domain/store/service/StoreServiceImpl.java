package com.goingon.reketbackend.domain.store.service;

import com.goingon.reketbackend.domain.category.service.CategoryService;
import com.goingon.reketbackend.domain.event.service.OpenEventChecker;
import com.goingon.reketbackend.domain.store.dto.request.StoreRequest;
import com.goingon.reketbackend.domain.store.dto.request.StoreSearchRequest;
import com.goingon.reketbackend.domain.store.dto.response.StoreResponse;
import com.goingon.reketbackend.domain.store.entity.Store;
import com.goingon.reketbackend.domain.store.exception.StoreErrorCode;
import com.goingon.reketbackend.domain.store.mapper.StoreMapper;
import com.goingon.reketbackend.global.exception.BusinessException;
import com.goingon.reketbackend.global.response.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class StoreServiceImpl implements StoreService {

    private final StoreMapper storeMapper;
    private final CategoryService categoryService;
    private final OpenEventChecker openEventChecker;

    @Override
    @Transactional
    public StoreResponse register(Long userId, StoreRequest request) {
        categoryService.validateExists(request.categoryId());

        Store store = Store.create(
                userId,
                request.categoryId(),
                request.name(),
                request.description(),
                request.imageUrl(),
                request.phoneNumber(),
                request.email(),
                request.businessRegistrationNumber()
        );
        storeMapper.insert(store);

        // createdAt 등 DB가 채운 값을 응답에 담기 위해 다시 조회한다.
        return StoreResponse.from(findStore(store.getStoreId()));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<StoreResponse> getStores(StoreSearchRequest request) {
        List<StoreResponse> content = storeMapper.findAll(request.categoryId(), request.offset(), request.size())
                .stream()
                .map(StoreResponse::from)
                .toList();
        long totalElements = storeMapper.countAll(request.categoryId());

        return PageResponse.of(content, request.page(), request.size(), totalElements);
    }

    @Override
    @Transactional(readOnly = true)
    public StoreResponse getStore(Long storeId) {
        return StoreResponse.from(findStore(storeId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<StoreResponse> getMyStores(Long userId) {
        return storeMapper.findAllByUserId(userId).stream()
                .map(StoreResponse::from)
                .toList();
    }

    @Override
    @Transactional
    public StoreResponse update(Long userId, Long storeId, StoreRequest request) {
        Store store = findOwnedStore(storeId, userId);
        categoryService.validateExists(request.categoryId());

        store.update(
                request.categoryId(),
                request.name(),
                request.description(),
                request.imageUrl(),
                request.phoneNumber(),
                request.email(),
                request.businessRegistrationNumber()
        );
        if (storeMapper.update(store) == 0) {
            // 조회 후 수정 사이에 삭제된 경우
            throw new BusinessException(StoreErrorCode.STORE_NOT_FOUND);
        }

        return StoreResponse.from(store);
    }

    /**
     * 소프트 삭제. 삭제 안 된 이벤트 중 재배정 마감 + 3시간 10분이 지나지 않은 것이 있으면 409로 막는다. (#65, #85 리뷰)
     * 판매가 끝나도 주문 취소·재배정이 재배정 마감까지, 마감 직전 배정의 확정이 그 뒤 3시간까지 이어진다(POL-END-007).
     * 그동안 상점이 삭제되면 상품 조회가 404가 되어 배정받은 사용자가 구매를 확정하지 못한다. 기준은 OpenEventChecker.ALLOCATION_GRACE.
     * <p>
     * 상점 행을 첫 조회에서 배타 잠금으로 읽는다. 이벤트 등록은 상점을 공유 잠금으로 확인하므로(validateOwner)
     * 등록 중이면 여기서 기다렸다가 커밋된 새 이벤트를 보고 거절한다. 잠금 읽기가 첫 조회라 그 뒤 이벤트 조회도
     * 잠금을 얻은 뒤의 최신 데이터를 본다(REPEATABLE READ 스냅샷이 잠금 전에 정해지지 않음).
     */
    @Override
    @Transactional
    public void delete(Long userId, Long storeId) {
        Store store = storeMapper.findByIdForUpdate(storeId)
                .orElseThrow(() -> new BusinessException(StoreErrorCode.STORE_NOT_FOUND));
        if (!store.isOwnedBy(userId)) {
            throw new BusinessException(StoreErrorCode.STORE_ACCESS_DENIED);
        }
        if (openEventChecker.hasOpenEvents(storeId)) {
            throw new BusinessException(StoreErrorCode.STORE_HAS_OPEN_EVENTS);
        }

        if (storeMapper.softDelete(storeId) != 1) {
            throw new IllegalStateException("잠금 아래에서 상점 삭제가 0건입니다. storeId=" + storeId);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasStores(Long userId) {
        return !storeMapper.findAllByUserId(userId).isEmpty();
    }

    /**
     * 이벤트·상품 쪽(A)에서 소유자를 확인할 때 쓴다. 상점 행을 공유 잠금으로 읽어, 확인한 트랜잭션이 끝날 때까지
     * 상점이 삭제되지 않게 한다(회의록 12/23 요청 2 합의). 상점을 삭제 중이면 기다렸다가 삭제된 상점이라 404가 된다.
     * <p>
     * 호출자의 트랜잭션에 readOnly 없이 참여해 잠금을 그 트랜잭션 끝까지 유지한다. 호출자는 주로 쓰기 트랜잭션
     * (이벤트·상품 등록·수정·삭제)이고, 읽기 전용 트랜잭션에서 불러도 동작한다(예: 판매자 재고 현황 조회, #87).
     * 잠금 순서: 호출자 잠금(이벤트·상품) → stores(FOR SHARE). 상점 배타 잠금(삭제)은 이벤트를 잠그지 않아 순환이 없다.
     */
    @Override
    @Transactional
    public void validateOwner(Long storeId, Long userId) {
        Store store = storeMapper.findByIdForShare(storeId)
                .orElseThrow(() -> new BusinessException(StoreErrorCode.STORE_NOT_FOUND));
        if (!store.isOwnedBy(userId)) {
            throw new BusinessException(StoreErrorCode.STORE_ACCESS_DENIED);
        }
    }

    private Store findStore(Long storeId) {
        return storeMapper.findById(storeId)
                .orElseThrow(() -> new BusinessException(StoreErrorCode.STORE_NOT_FOUND));
    }

    private Store findOwnedStore(Long storeId, Long userId) {
        Store store = findStore(storeId);
        if (!store.isOwnedBy(userId)) {
            throw new BusinessException(StoreErrorCode.STORE_ACCESS_DENIED);
        }
        return store;
    }
}
