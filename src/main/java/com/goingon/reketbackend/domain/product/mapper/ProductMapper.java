package com.goingon.reketbackend.domain.product.mapper;

import com.goingon.reketbackend.domain.product.dto.request.UpdateProductRequest;
import com.goingon.reketbackend.domain.product.dto.response.ProductDetailResponse;
import com.goingon.reketbackend.domain.product.dto.response.ProductListResponse;
import com.goingon.reketbackend.domain.product.dto.response.ProductStockStatusResponse;
import com.goingon.reketbackend.domain.product.entity.Product;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

@Mapper
public interface ProductMapper {

    // 반환값은 INSERT 행 수이며 생성된 PK는 product.getProductId()로 확인한다.
    int insert(Product product);

    Optional<ProductDetailResponse> findDetailById(@Param("productId") Long productId);

    Optional<Long> findEventIdForShare(@Param("productId") Long productId);

    List<ProductListResponse> findByEventId(@Param("eventId") Long eventId);

    // 판매자용 상품별 재고 현황 조회
    List<ProductStockStatusResponse> findStockStatusesByEventId(@Param("eventId") Long eventId);

    // 상품 수정 및 삭제를 위한 배타적 잠금
    Optional<Product> findByIdForUpdate(@Param("productId") Long productId);

    // 상품 정보 부분 수정
    int update(@Param("productId") Long productId, @Param("request") UpdateProductRequest request);

    // 상품 논리 삭제
    int softDelete(@Param("productId") Long productId);


}
