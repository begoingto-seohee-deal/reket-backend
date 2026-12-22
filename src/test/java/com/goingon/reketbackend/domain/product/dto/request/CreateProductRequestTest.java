package com.goingon.reketbackend.domain.product.dto.request;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class CreateProductRequestTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();

    @AfterAll
    static void closeFactory() {
        FACTORY.close();
    }

    @Test
    @DisplayName("가격 0원, 구매 한도와 초기 재고 1개, 선택 입력 생략을 허용한다")
    void acceptMinimumValues() {
        var request = new CreateProductRequest("상품", null, null, 0L, 1, 1);
        assertThat(VALIDATOR.validate(request)).isEmpty();
    }

    @Test
    @DisplayName("상품명 공백과 필수 수량 및 가격 누락을 거절한다")
    void rejectMissingFields() {
        var request = new CreateProductRequest("  ", null, null, null, null, null);
        assertThat(VALIDATOR.validate(request)).extracting(v -> v.getPropertyPath().toString())
            .containsExactlyInAnyOrder("name", "price", "purchaseLimit", "initialStock");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    @DisplayName("음수 가격과 1 미만의 구매 한도 및 초기 재고를 거절한다")
    void rejectInvalidNumbers(int quantity) {
        var request = new CreateProductRequest("상품", null, null, -1L, quantity, quantity);
        assertThat(VALIDATOR.validate(request)).extracting(v -> v.getPropertyPath().toString())
            .containsExactlyInAnyOrder("price", "purchaseLimit", "initialStock");
    }

    @Test
    @DisplayName("상품명과 이미지 URL의 길이 및 설명의 UTF-8 저장 한도를 검증한다")
    void validateStorageLimits() {
        String name = "가".repeat(100);
        String description = "나".repeat(21_845);
        String url = "a".repeat(500);
        var valid = new CreateProductRequest(name, description, url, 1L, 1, 1);
        var invalid = new CreateProductRequest(name + "a", description + "b", url + "c", 1L, 1, 1);

        assertThat(VALIDATOR.validate(valid)).isEmpty();
        assertThat(VALIDATOR.validate(invalid)).extracting(v -> v.getPropertyPath().toString())
            .containsExactlyInAnyOrder("name", "description", "imageUrl");
    }
}
