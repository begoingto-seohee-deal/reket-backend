package com.goingon.reketbackend.domain.inventory.batch;

import com.goingon.reketbackend.domain.inventory.service.ReconciliationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

class ProductIdReaderTest {

    @Test
    @DisplayName("상품이 한 페이지보다 많아도 마지막 ID 다음부터 이어서 끝까지 읽는다")
    void readsAllPages() {
        ReconciliationService service = mock(ReconciliationService.class);
        given(service.findProductIds(0, 2)).willReturn(List.of(3L, 5L));
        given(service.findProductIds(5, 2)).willReturn(List.of(9L));
        given(service.findProductIds(9, 2)).willReturn(List.of());
        ProductIdReader reader = new ProductIdReader(service, 2);

        assertThat(List.of(reader.read(), reader.read(), reader.read())).containsExactly(3L, 5L, 9L);
        assertThat(reader.read()).isNull();
    }
}
