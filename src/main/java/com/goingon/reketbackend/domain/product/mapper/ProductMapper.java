package com.goingon.reketbackend.domain.product.mapper;

import com.goingon.reketbackend.domain.product.dto.response.ProductDetailResponse;
import com.goingon.reketbackend.domain.product.dto.response.ProductListResponse;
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
    // 상품 존재 여부 확인 및 공유 잠금 획득
    Optional<Long> findActiveProductIdForShare(@Param("productId") Long productId    );
    List<ProductListResponse> findByEventId(@Param("eventId") Long eventId);
}
