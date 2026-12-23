package com.goingon.reketbackend.domain.store.service;

import com.goingon.reketbackend.domain.category.service.CategoryService;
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
     * 소프트 삭제.
     * TODO: 진행 중·예정 판매 이벤트가 있으면 삭제를 막는다. A의 EventService 구현 후 추가 (#11)
     */
    @Override
    @Transactional
    public void delete(Long userId, Long storeId) {
        findOwnedStore(storeId, userId);

        if (storeMapper.softDelete(storeId) == 0) {
            throw new BusinessException(StoreErrorCode.STORE_NOT_FOUND);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasStores(Long userId) {
        return !storeMapper.findAllByUserId(userId).isEmpty();
    }

    @Override
    @Transactional(readOnly = true)
    public void validateOwner(Long storeId, Long userId) {
        findOwnedStore(storeId, userId);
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
