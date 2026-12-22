package com.goingon.reketbackend.domain.product.service;

import com.goingon.reketbackend.domain.event.dto.response.EventDetailResponse;
import com.goingon.reketbackend.domain.event.exception.EventErrorCode;
import com.goingon.reketbackend.domain.event.service.EventService;
import com.goingon.reketbackend.domain.inventory.service.InventoryService;
import com.goingon.reketbackend.domain.inventory.service.InventoryService.StockSnapshot;
import com.goingon.reketbackend.domain.product.dto.request.CreateProductRequest;
import com.goingon.reketbackend.domain.product.dto.request.UpdateProductRequest;
import com.goingon.reketbackend.domain.product.dto.response.ProductDetailResponse;
import com.goingon.reketbackend.domain.product.dto.response.ProductListResponse;
import com.goingon.reketbackend.domain.product.entity.Product;
import com.goingon.reketbackend.domain.product.exception.ProductErrorCode;
import com.goingon.reketbackend.domain.product.mapper.ProductMapper;
import com.goingon.reketbackend.domain.store.exception.StoreErrorCode;
import com.goingon.reketbackend.domain.store.service.StoreService;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProductServiceImplTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-22T01:00:00Z"), ZoneId.of("Asia/Seoul"));
    private static final long USER = 2L, STORE = 5L, EVENT = 8L, ID = 13L;
    private static final CreateProductRequest CREATE = new CreateProductRequest("빵", "설명", "img", 1000L, 5, 10);
    private static final UpdateProductRequest ALL = new UpdateProductRequest("케이크", "새 설명", "new", 2000L, 3, 8);
    private static final ProductDetailResponse DETAIL =
        new ProductDetailResponse(ID, EVENT, "케이크", "새 설명", "new", 2000L, 3, 8);

    @Mock private ProductMapper mapper;
    @Mock private EventService events;
    @Mock private StoreService stores;
    @Mock private InventoryService stock;
    private ProductServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ProductServiceImpl(mapper, events, stores, stock, CLOCK);
    }

    private void eventStartingIn(int seconds) {
        when(events.getEventDetail(EVENT)).thenReturn(EventDetailResponse.builder()
            .eventId(EVENT).storeId(STORE).startAt(LocalDateTime.now(CLOCK).plusSeconds(seconds)).build());
    }

    private void existingProduct(int seconds) {
        when(stock.findAndLockByProductId(ID)).thenReturn(Optional.of(new StockSnapshot(10, 0)));
        when(mapper.findByIdForUpdate(ID)).thenReturn(Optional.of(CREATE.toEntity(EVENT)));
        eventStartingIn(seconds);
    }

    private void rejects(Executable action, Enum<?> code) {
        assertThat(assertThrows(BusinessException.class, action).getErrorCode()).isSameAs(code);
    }

    @Test
    @DisplayName("판매 1초 전 소유자를 확인하고 생성된 상품 키로 초기 재고를 등록한다")
    void createBeforeSale() {
        // Given
        eventStartingIn(1);
        when(mapper.insert(any())).thenAnswer(call -> {
            Product product = call.getArgument(0);
            assertThat(product).usingRecursiveComparison().isEqualTo(CREATE.toEntity(EVENT));
            ReflectionTestUtils.setField(product, "productId", ID);
            return 1;
        });

        // When
        Long id = service.createProduct(USER, EVENT, CREATE);

        // Then
        assertThat(id).isEqualTo(ID);
        var order = inOrder(stores, mapper, stock);
        order.verify(stores).validateOwner(STORE, USER);
        order.verify(mapper).insert(any());
        order.verify(stock).initializeStock(ID, 10);
    }

    @Test
    @DisplayName("없는 이벤트에는 상품 등록과 목록 조회를 진행하지 않는다")
    void missingEvent() {
        when(events.getEventDetail(EVENT)).thenThrow(new BusinessException(EventErrorCode.EVENT_NOT_FOUND));

        rejects(() -> service.createProduct(USER, EVENT, CREATE), EventErrorCode.EVENT_NOT_FOUND);
        rejects(() -> service.getProductsByEventId(EVENT), EventErrorCode.EVENT_NOT_FOUND);
        verifyNoInteractions(stores, mapper, stock);
    }

    @ParameterizedTest
    @ValueSource(strings = {"create", "update", "delete"})
    @DisplayName("타 판매자의 등록·수정·삭제는 소유권 검사에서 중단한다")
    void unauthorizedSeller(String action) {
        if (action.equals("create")) {
            eventStartingIn(1);
        } else {
            existingProduct(1);
        }
        doThrow(new BusinessException(StoreErrorCode.STORE_ACCESS_DENIED)).when(stores).validateOwner(STORE, USER);

        rejects(switch (action) {
            case "create" -> () -> service.createProduct(USER, EVENT, CREATE);
            case "update" -> () -> service.updateProduct(USER, ID, ALL);
            default -> () -> service.deleteProduct(USER, ID);
        }, StoreErrorCode.STORE_ACCESS_DENIED);

        verify(mapper, never()).insert(any());
        verify(mapper, never()).softDelete(any());
        verify(stock, never()).initializeStock(any(), anyInt());
        assertNoUpdate();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    @DisplayName("판매 시작 시각부터 상품 등록과 삭제를 차단한다")
    void saleClosed(int seconds) {
        existingProduct(seconds);

        rejects(() -> service.createProduct(USER, EVENT, CREATE), ProductErrorCode.PRODUCT_REGISTRATION_CLOSED);
        verifyNoInteractions(stock, mapper);
        rejects(() -> service.deleteProduct(USER, ID), ProductErrorCode.PRODUCT_DELETE_RESTRICTED);
        verify(mapper, never()).softDelete(any());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    @DisplayName("등록 행 수가 잘못되거나 키가 누락되면 재고를 만들지 않는다")
    void invalidInsert(int rows) {
        eventStartingIn(1);
        when(mapper.insert(any())).thenAnswer(call -> {
            if (rows != 1) {
                ReflectionTestUtils.setField(call.getArgument(0, Product.class), "productId", ID);
            }
            return rows;
        });

        assertThrows(IllegalStateException.class, () -> service.createProduct(USER, EVENT, CREATE));
        verifyNoInteractions(stock);
    }

    @Test
    @DisplayName("상품 공유 잠금 조회는 해당 상품의 판매 이벤트 ID를 반환한다")
    void getEventIdForShare() {
        when(mapper.findEventIdForShare(ID)).thenReturn(Optional.of(EVENT));

        Long eventId = service.getEventIdForShare(ID);

        assertThat(eventId).isEqualTo(EVENT);
        verify(mapper).findEventIdForShare(ID);
    }

    @Test
    @DisplayName("공유 잠금 대상 상품이 없으면 상품 미존재 예외를 던진다")
    void getEventIdForShareNotFound() {
        when(mapper.findEventIdForShare(ID)).thenReturn(Optional.empty());

        rejects(() -> service.getEventIdForShare(ID), ProductErrorCode.PRODUCT_NOT_FOUND);
        verify(mapper).findEventIdForShare(ID);
    }

    @Test
    @DisplayName("상세 조회는 판매 가능 재고를 포함한 상품을 반환한다")
    void detail() {
        when(mapper.findDetailById(ID)).thenReturn(Optional.of(DETAIL));
        assertThat(service.getProductDetail(ID)).isEqualTo(DETAIL);
    }

    @Test
    @DisplayName("삭제되거나 존재하지 않는 상품의 상세 조회와 삭제를 거절한다")
    void unavailableProduct() {
        when(stock.findAndLockByProductId(ID)).thenReturn(Optional.empty());
        when(mapper.findDetailById(ID)).thenReturn(Optional.empty());
        when(mapper.findByIdForUpdate(ID)).thenReturn(Optional.empty());

        rejects(() -> service.getProductDetail(ID), ProductErrorCode.PRODUCT_NOT_FOUND);
        rejects(() -> service.deleteProduct(USER, ID), ProductErrorCode.PRODUCT_NOT_FOUND);

        var order = inOrder(stock, mapper);
        order.verify(stock).findAndLockByProductId(ID);
        order.verify(mapper).findByIdForUpdate(ID);
        verify(mapper, never()).softDelete(any());
        verifyNoInteractions(events, stores);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PATCH", "DELETE"})
    @DisplayName("활성 상품의 재고가 누락되면 수정·삭제를 중단하고 내부 상태 오류를 발생시킨다")
    void missingStock(String method) {
        when(stock.findAndLockByProductId(ID)).thenReturn(Optional.empty());
        when(mapper.findByIdForUpdate(ID)).thenReturn(Optional.of(CREATE.toEntity(EVENT)));

        Executable action = method.equals("PATCH")
            ? () -> service.updateProduct(USER, ID, ALL)
            : () -> service.deleteProduct(USER, ID);
        assertThrows(IllegalStateException.class, action);

        var order = inOrder(stock, mapper);
        order.verify(stock).findAndLockByProductId(ID);
        order.verify(mapper).findByIdForUpdate(ID);
        verifyNoInteractions(events, stores);
        verify(mapper, never()).softDelete(any());
        assertNoUpdate();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("이벤트 확인 후 상품 목록 또는 빈 목록을 반환한다")
    void list(boolean empty) {
        eventStartingIn(1);
        List<ProductListResponse> result = empty ? List.of()
            : List.of(new ProductListResponse(ID, EVENT, "빵", "img", 1000L, 5, 10));
        when(mapper.findByEventId(EVENT)).thenReturn(result);

        assertThat(service.getProductsByEventId(EVENT)).isEqualTo(result);
        var order = inOrder(events, mapper);
        order.verify(events).getEventDetail(EVENT);
        order.verify(mapper).findByEventId(EVENT);
    }

    @Test
    @DisplayName("빈 수정 요청은 잠금 획득 전에 거절한다")
    void emptyUpdate() {
        var request = new UpdateProductRequest(null, null, null, null, null, null);
        rejects(() -> service.updateProduct(USER, ID, request), ProductErrorCode.EMPTY_PRODUCT_UPDATE);
        verifyNoInteractions(mapper, events, stores, stock);
    }

    @Test
    @DisplayName("판매 직전 재고와 상품 순으로 잠그고 전체 수정 후 최신 상세를 반환한다")
    void updateAll() {
        // Given
        existingProduct(1);
        when(mapper.update(ID, ALL)).thenReturn(1);
        when(mapper.findDetailById(ID)).thenReturn(Optional.of(DETAIL));

        // When
        var result = service.updateProduct(USER, ID, ALL);

        // Then
        assertThat(result).isEqualTo(DETAIL);
        var order = inOrder(stock, mapper, stores);
        order.verify(stock).findAndLockByProductId(ID);
        order.verify(mapper).findByIdForUpdate(ID);
        order.verify(stores).validateOwner(STORE, USER);
        order.verify(mapper).update(ID, ALL);
        order.verify(stock).updateInitialStock(ID, 8);
        order.verify(mapper).findDetailById(ID);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    @DisplayName("판매 시작 시각과 이후에도 이름·설명·이미지만 수정할 수 있다")
    void updateDisplayFields(int seconds) {
        existingProduct(seconds);
        var request = new UpdateProductRequest("케이크", "새 설명", "new", null, null, null);
        when(mapper.update(ID, request)).thenReturn(1);
        when(mapper.findDetailById(ID)).thenReturn(Optional.of(DETAIL));

        assertThat(service.updateProduct(USER, ID, request)).isEqualTo(DETAIL);
        verify(mapper).update(ID, request);
        verify(stock, never()).updateInitialStock(any(), anyInt());
    }

    @ParameterizedTest
    @CsvSource({"0,1,,", "0,,1,", "0,,,1", "-1,1,,", "-1,,1,", "-1,,,1"})
    @DisplayName("판매 시작 시각부터 가격·한도·재고 중 하나라도 포함하면 전체 요청을 거절한다")
    void restrictedUpdate(int seconds, Long price, Integer limit, Integer quantity) {
        existingProduct(seconds);
        var request = new UpdateProductRequest("변경", null, null, price, limit, quantity);

        rejects(() -> service.updateProduct(USER, ID, request), ProductErrorCode.PRODUCT_UPDATE_RESTRICTED);
        assertNoUpdate();
    }

    private void assertNoUpdate() {
        verify(mapper, never()).update(any(), any());
        verify(mapper, never()).findDetailById(any());
        verify(stock, never()).updateInitialStock(any(), anyInt());
    }

    @Test
    @DisplayName("재고만 수정하면 상품 테이블을 갱신하지 않는다")
    void onlyStock() {
        existingProduct(1);
        var request = new UpdateProductRequest(null, null, null, null, null, 8);
        when(mapper.findDetailById(ID)).thenReturn(Optional.of(DETAIL));

        assertThat(service.updateProduct(USER, ID, request)).isEqualTo(DETAIL);
        verify(stock).updateInitialStock(ID, 8);
        verify(mapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("판매 전 소유자가 재고와 상품을 잠근 뒤 논리 삭제한다")
    void deleteBeforeSale() {
        existingProduct(1);
        when(mapper.softDelete(ID)).thenReturn(1);

        service.deleteProduct(USER, ID);

        var order = inOrder(stock, mapper, stores);
        order.verify(stock).findAndLockByProductId(ID);
        order.verify(mapper).findByIdForUpdate(ID);
        order.verify(stores).validateOwner(STORE, USER);
        order.verify(mapper).softDelete(ID);
    }
}
