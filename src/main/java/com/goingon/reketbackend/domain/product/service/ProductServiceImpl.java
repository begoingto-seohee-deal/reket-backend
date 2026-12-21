package com.goingon.reketbackend.domain.product.service;

import com.goingon.reketbackend.domain.event.dto.response.EventDetailResponse;
import com.goingon.reketbackend.domain.event.service.EventService;
import com.goingon.reketbackend.domain.inventory.service.InventoryService;
import com.goingon.reketbackend.domain.product.dto.request.CreateProductRequest;
import com.goingon.reketbackend.domain.product.dto.response.ProductDetailResponse;
import com.goingon.reketbackend.domain.product.dto.response.ProductListResponse;
import com.goingon.reketbackend.domain.product.entity.Product;
import com.goingon.reketbackend.domain.product.exception.ProductErrorCode;
import com.goingon.reketbackend.domain.product.mapper.ProductMapper;
import com.goingon.reketbackend.domain.store.service.StoreService;
import com.goingon.reketbackend.global.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ProductServiceImpl implements ProductService{
    private final ProductMapper productMapper;
    private final EventService eventService;
    private final StoreService storeService;
    private final InventoryService inventoryService;
    private final Clock clock;

    @Override
    @Transactional
    public Long createProduct(
        Long userId,
        Long eventId,
        CreateProductRequest request
    ) {
        // 1. 판매 이벤트 존재 여부 확인
        EventDetailResponse event =
            eventService.getEventDetail(eventId);

        // 2. 상점 소유권 검증
        storeService.validateOwner(event.getStoreId(), userId);

        // 3. 판매 시작 여부 검증
        if (!LocalDateTime
            .now(clock).isBefore(event.getStartAt())) {
            throw new BusinessException(
                ProductErrorCode.PRODUCT_REGISTRATION_CLOSED
            );
        }

        // 4. 상품 Entity 생성
        Product product = request.toEntity(eventId);

        // 5. 상품 등록
        int insertedRows = productMapper.insert(product);

        if (insertedRows != 1 || product.getProductId() == null) {
            throw new IllegalStateException(
                "상품 등록에 실패했습니다."
            );
        }

        // 6. 초기 재고 생성
        inventoryService.initializeStock(
            product.getProductId(),
            request.initialStock()
        );

        return product.getProductId();
    }

    @Override
    @Transactional(readOnly = true)
    public ProductDetailResponse getProductDetail(Long productId) {
        return productMapper.findDetailById(productId)
            .orElseThrow(() ->
                new BusinessException(
                    ProductErrorCode.PRODUCT_NOT_FOUND
                )
            );
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProductListResponse> getProductsByEventId(Long eventId) {

        // 판매 이벤트 존재 여부 검증
        eventService.getEventDetail(eventId);

        // 이벤트별 상품 목록 조회
        return productMapper.findByEventId(eventId);
    }

    @Override
    public void deleteProduct(Long userId, Long productId) {

    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void validateActiveProductForShare(Long productId) {
        productMapper.findActiveProductIdForShare(productId)
            .orElseThrow(() ->
                new BusinessException(
                    ProductErrorCode.PRODUCT_NOT_FOUND
                )
            );
    }
}
