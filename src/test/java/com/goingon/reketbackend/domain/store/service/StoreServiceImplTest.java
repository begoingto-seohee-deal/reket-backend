package com.goingon.reketbackend.domain.store.service;

import com.goingon.reketbackend.domain.category.exception.CategoryErrorCode;
import com.goingon.reketbackend.domain.category.service.CategoryService;
import com.goingon.reketbackend.domain.store.dto.request.StoreRequest;
import com.goingon.reketbackend.domain.store.entity.Store;
import com.goingon.reketbackend.domain.store.exception.StoreErrorCode;
import com.goingon.reketbackend.domain.store.mapper.StoreMapper;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class StoreServiceImplTest {

    private static final Long OWNER_ID = 1L;
    private static final Long OTHER_ID = 2L;
    private static final Long STORE_ID = 10L;
    private static final StoreRequest REQUEST = new StoreRequest(
            1, "모찌 상점", "설명", null, "02-123-4567", null, "123-45-67890");

    @Mock
    private StoreMapper storeMapper;

    @Mock
    private CategoryService categoryService;

    @InjectMocks
    private StoreServiceImpl storeService;

    private static Store ownedStore() {
        return Store.create(OWNER_ID, 1, "모찌 상점", null, null, "02-123-4567", null, "123-45-67890");
    }

    @Test
    @DisplayName("없는 카테고리로 등록하면 CATEGORY_NOT_FOUND 예외가 발생하고 저장하지 않는다")
    void registerUnknownCategory() {
        willThrow(new BusinessException(CategoryErrorCode.CATEGORY_NOT_FOUND))
                .given(categoryService).validateExists(1);

        assertThatThrownBy(() -> storeService.register(OWNER_ID, REQUEST))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(CategoryErrorCode.CATEGORY_NOT_FOUND);

        verify(storeMapper, never()).insert(any());
    }

    @Test
    @DisplayName("소유자면 validateOwner가 통과한다")
    void validateOwner() {
        given(storeMapper.findById(STORE_ID)).willReturn(Optional.of(ownedStore()));

        assertThatCode(() -> storeService.validateOwner(STORE_ID, OWNER_ID)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("소유자가 아니면 validateOwner에서 STORE_ACCESS_DENIED 예외가 발생한다")
    void validateOwnerDenied() {
        given(storeMapper.findById(STORE_ID)).willReturn(Optional.of(ownedStore()));

        assertThatThrownBy(() -> storeService.validateOwner(STORE_ID, OTHER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(StoreErrorCode.STORE_ACCESS_DENIED);
    }

    @Test
    @DisplayName("없거나 삭제된 상점이면 validateOwner에서 STORE_NOT_FOUND 예외가 발생한다")
    void validateOwnerNotFound() {
        given(storeMapper.findById(STORE_ID)).willReturn(Optional.empty());

        assertThatThrownBy(() -> storeService.validateOwner(STORE_ID, OWNER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(StoreErrorCode.STORE_NOT_FOUND);
    }

    @Test
    @DisplayName("소유자가 아니면 수정하지 않고 STORE_ACCESS_DENIED 예외가 발생한다")
    void updateNotOwner() {
        given(storeMapper.findById(STORE_ID)).willReturn(Optional.of(ownedStore()));

        assertThatThrownBy(() -> storeService.update(OTHER_ID, STORE_ID, REQUEST))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(StoreErrorCode.STORE_ACCESS_DENIED);

        verify(storeMapper, never()).update(any());
    }

    @Test
    @DisplayName("조회 후 수정 사이에 삭제되어 0건이 수정되면 STORE_NOT_FOUND 예외가 발생한다")
    void updateDeletedConcurrently() {
        given(storeMapper.findById(STORE_ID)).willReturn(Optional.of(ownedStore()));
        given(storeMapper.update(any())).willReturn(0);

        assertThatThrownBy(() -> storeService.update(OWNER_ID, STORE_ID, REQUEST))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(StoreErrorCode.STORE_NOT_FOUND);
    }

    @Test
    @DisplayName("소유자가 아니면 삭제하지 않고 STORE_ACCESS_DENIED 예외가 발생한다")
    void deleteNotOwner() {
        given(storeMapper.findById(STORE_ID)).willReturn(Optional.of(ownedStore()));

        assertThatThrownBy(() -> storeService.delete(OTHER_ID, STORE_ID))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(StoreErrorCode.STORE_ACCESS_DENIED);

        verify(storeMapper, never()).softDelete(anyLong());
    }

    @Test
    @DisplayName("동시에 삭제되어 0건이 삭제되면 STORE_NOT_FOUND 예외가 발생한다")
    void deleteDeletedConcurrently() {
        given(storeMapper.findById(STORE_ID)).willReturn(Optional.of(ownedStore()));
        given(storeMapper.softDelete(STORE_ID)).willReturn(0);

        assertThatThrownBy(() -> storeService.delete(OWNER_ID, STORE_ID))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(StoreErrorCode.STORE_NOT_FOUND);
    }
}
