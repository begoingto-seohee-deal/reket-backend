package com.goingon.reketbackend.domain.product.service;

import com.goingon.reketbackend.domain.product.dto.request.CreateProductRequest;
import com.goingon.reketbackend.domain.product.dto.request.UpdateProductRequest;
import com.goingon.reketbackend.domain.product.dto.response.ProductDetailResponse;
import com.goingon.reketbackend.domain.product.dto.response.ProductListResponse;
import com.goingon.reketbackend.domain.product.dto.response.ProductStockStatusResponse;

import java.util.List;

public interface ProductService {

    // 상품 등록 및 초기 재고 생성
    Long createProduct(
        Long userId,
        Long eventId,
        CreateProductRequest request
    );

    // 상품 상세 조회
    ProductDetailResponse getProductDetail(Long productId);

    // 이벤트별 상품 목록 조회
    List<ProductListResponse> getProductsByEventId(Long eventId);

    // 판매자용 이벤트 상품별 재고 현황 조회 (상점 소유자만)
    List<ProductStockStatusResponse> getStockStatuses(Long userId, Long eventId);

    // 상품 정보 수정
    ProductDetailResponse updateProduct(
        Long userId,
        Long productId,
        UpdateProductRequest request
    );
    // 상품 논리 삭제
    void deleteProduct(Long userId, Long productId);

    // 활성 상품 공유 잠금 획득 및 판매 이벤트 ID 반환
    Long getEventIdForShare(Long productId);
}
