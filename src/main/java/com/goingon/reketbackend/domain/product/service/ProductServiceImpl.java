package com.goingon.reketbackend.domain.product.service;

import com.goingon.reketbackend.domain.event.dto.response.EventDetailResponse;
import com.goingon.reketbackend.domain.event.service.EventService;
import com.goingon.reketbackend.domain.inventory.service.InventoryService;
import com.goingon.reketbackend.domain.inventory.service.InventoryService.StockSnapshot;
import com.goingon.reketbackend.domain.product.dto.request.CreateProductRequest;
import com.goingon.reketbackend.domain.product.dto.request.UpdateProductRequest;
import com.goingon.reketbackend.domain.product.dto.response.ProductDetailResponse;
import com.goingon.reketbackend.domain.product.dto.response.ProductListResponse;
import com.goingon.reketbackend.domain.product.dto.response.ProductStockStatusResponse;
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
import java.util.Optional;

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
    @Transactional(readOnly = true)
    public List<ProductStockStatusResponse> getStockStatuses(Long userId, Long eventId) {

        // 판매 이벤트 존재 여부 및 상점 소유권 검증
        EventDetailResponse event = eventService.getEventDetail(eventId);
        storeService.validateOwner(event.getStoreId(), userId);

        return productMapper.findStockStatusesByEventId(eventId);
    }

    @Override
    @Transactional
    public void deleteProduct(Long userId, Long productId) {

        // 1. 재고·상품 잠금 및 소유권 검증
        EventDetailResponse event =
            lockProductAndValidateOwner(userId, productId);

        // 2. 판매 시작 여부 검증
        if (!LocalDateTime.now(clock).isBefore(event.getStartAt())) {
            throw new BusinessException(
                ProductErrorCode.PRODUCT_DELETE_RESTRICTED
            );
        }

        // 3. 상품 논리 삭제
        int updatedRows = productMapper.softDelete(productId);

        // 4. 삭제 결과 검증
        if (updatedRows != 1) {
            throw new IllegalStateException(
                "상품 삭제에 실패했습니다."
            );
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Long getEventIdForShare(Long productId) {
        return productMapper.findEventIdForShare(productId)
            .orElseThrow(() ->
                new BusinessException(
                    ProductErrorCode.PRODUCT_NOT_FOUND
                )
            );
    }

    @Override
    @Transactional
    public ProductDetailResponse updateProduct(
        Long userId,
        Long productId,
        UpdateProductRequest request
    ) {
        // 1. 수정 요청 검증
        if (!request.hasChanges()) {
            throw new BusinessException(
                ProductErrorCode.EMPTY_PRODUCT_UPDATE
            );
        }

        // 2. 재고·상품 잠금 및 소유권 검증
        EventDetailResponse event =
            lockProductAndValidateOwner(userId, productId);

        // 3. 판매 시작 이후 수정 제한 검증
        boolean saleStarted =
            !LocalDateTime.now(clock).isBefore(event.getStartAt());

        if (saleStarted && request.hasRestrictedFields()) {
            throw new BusinessException(
                ProductErrorCode.PRODUCT_UPDATE_RESTRICTED
            );
        }

        // 4. 상품 정보 수정
        if (request.hasProductChanges()) {
            int updatedRows = productMapper.update(productId, request);

            if (updatedRows != 1) {
                throw new IllegalStateException(
                    "상품 정보 수정에 실패했습니다."
                );
            }
        }

        // 5. 초기 재고 수정
        if (request.initialStock() != null) {
            inventoryService.updateInitialStock(
                productId,
                request.initialStock()
            );
        }

        // 변경된 상품 정보 반환
        return getProductDetail(productId);
    }
    /**
     * 상품 수정 및 삭제를 위한 잠금과 소유권 검증
     * 잠금 순서: inventories → products
     */
    private EventDetailResponse lockProductAndValidateOwner(
        Long userId,
        Long productId
    ) {
        // 1. 재고 배타적 잠금
        Optional<StockSnapshot> stock =
            inventoryService.findAndLockByProductId(productId);

        // 2. 상품 조회 및 배타적 잠금
        Product product = productMapper.findByIdForUpdate(productId)
            .orElseThrow(() ->
                new BusinessException(
                    ProductErrorCode.PRODUCT_NOT_FOUND
                )
            );

        // 3. 상품은 존재하지만 재고가 없는 경우
        if (stock.isEmpty()) {
            throw new IllegalStateException(
                "상품에 연결된 재고 정보가 존재하지 않습니다. productId=" + productId
            );
        }

        // 4. 판매 이벤트 조회
        EventDetailResponse event =
            eventService.getEventDetail(product.getEventId());

        // 5. 상점 소유자 검증
        storeService.validateOwner(event.getStoreId(), userId);

        return event;
    }

}
