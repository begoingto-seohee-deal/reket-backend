package com.goingon.reketbackend.domain.product.dto.request;

import com.goingon.reketbackend.domain.product.entity.Product;
import com.goingon.reketbackend.domain.product.validation.Utf8ByteLength;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record CreateProductRequest(
    @NotBlank(message = "상품명은 필수입니다.")
    @Size(max = 100, message = "상품명은 100자 이하여야 합니다.")
    String name,

    @Utf8ByteLength(max = 65_535, message = "상품 설명은 UTF-8 기준 65,535바이트 이하여야 합니다.")
    String description,

    @Size(max = 500, message = "이미지 URL은 500자 이하여야 합니다.")
    String imageUrl,

    @NotNull(message = "가격은 필수입니다.")
    @PositiveOrZero(message = "가격은 0원 이상이어야 합니다.")
    Long price,

    @NotNull(message = "구매 한도는 필수입니다.")
    @Positive(message = "구매 한도는 1개 이상이어야 합니다.")
    Integer purchaseLimit,

    @NotNull(message = "초기 재고는 필수입니다.")
    @Positive(message = "초기 재고는 1개 이상이어야 합니다.")
    Integer initialStock
) {
    public Product toEntity(Long eventId) {
        return Product.builder()
            .eventId(eventId)
            .name(name)
            .description(description)
            .imageUrl(imageUrl)
            .price(price)
            .purchaseLimit(purchaseLimit)
            .build();
    }
}
