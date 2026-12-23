package com.goingon.reketbackend.domain.product.controller;

import com.goingon.reketbackend.domain.product.dto.request.CreateProductRequest;
import com.goingon.reketbackend.domain.product.dto.request.UpdateProductRequest;
import com.goingon.reketbackend.domain.product.dto.response.ProductDetailResponse;
import com.goingon.reketbackend.domain.product.dto.response.ProductListResponse;
import com.goingon.reketbackend.domain.product.dto.response.ProductStockStatusResponse;
import com.goingon.reketbackend.domain.product.service.ProductService;
import com.goingon.reketbackend.global.response.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static com.goingon.reketbackend.global.response.ApiResponse.ok;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ProductController {

    private final ProductService productService;

    // 상품 등록
    @PostMapping("/events/{eventId}/products")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Long> createProduct(
        @AuthenticationPrincipal Long userId,
        @PathVariable("eventId") Long eventId,
        @Valid @RequestBody CreateProductRequest request
    ) {
        Long productId =
            productService.createProduct(userId, eventId, request);

        return ok(productId);
    }

    // 이벤트별 상품 목록 조회
    @GetMapping("/events/{eventId}/products")
    public ApiResponse<List<ProductListResponse>> getProductsByEventId(
        @PathVariable("eventId") Long eventId
    ) {
        return ok(productService.getProductsByEventId(eventId));
    }

    // 판매자용 재고 현황 조회 (상점 소유자만)
    @GetMapping("/events/{eventId}/products/stocks")
    public ApiResponse<List<ProductStockStatusResponse>> getStockStatuses(
        @AuthenticationPrincipal Long userId,
        @PathVariable("eventId") Long eventId
    ) {
        return ok(productService.getStockStatuses(userId, eventId));
    }

    // 상품 상세 조회
    @GetMapping("/products/{productId}")
    public ApiResponse<ProductDetailResponse> getProductDetail(
        @PathVariable("productId") Long productId
    ) {
        return ok(productService.getProductDetail(productId));
    }

    // 상품 수정
    @PatchMapping("/products/{productId}")
    public ApiResponse<ProductDetailResponse> updateProduct(
        @AuthenticationPrincipal Long userId,
        @PathVariable("productId") Long productId,
        @Valid @RequestBody UpdateProductRequest request
    ) {
        return ok(productService.updateProduct(
            userId,
            productId,
            request
        ));
    }

    // 상품 삭제
    @DeleteMapping("/products/{productId}")
    public ApiResponse<Void> deleteProduct(
        @AuthenticationPrincipal Long userId,
        @PathVariable("productId") Long productId
    ) {
        productService.deleteProduct(userId, productId);

        return ok();
    }
}
