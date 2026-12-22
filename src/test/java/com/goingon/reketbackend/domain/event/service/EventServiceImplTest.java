package com.goingon.reketbackend.domain.event.service;

import com.goingon.reketbackend.domain.event.dto.request.CreateEventRequest;
import com.goingon.reketbackend.domain.event.dto.request.UpdateEventRequest;
import com.goingon.reketbackend.domain.event.entity.SaleEvent;
import com.goingon.reketbackend.domain.event.exception.EventErrorCode;
import com.goingon.reketbackend.domain.event.mapper.EventMapper;
import com.goingon.reketbackend.domain.store.service.StoreService;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EventServiceImplTest {

    // 실제 DB에 접근하지 않는 가짜 Mapper 객체 생성
    @Mock
    private EventMapper eventMapper;

    // 상점 소유권 검증을 위한 가짜 Service 객체 생성
    @Mock
    private StoreService storeService;

    // 시간 제어를 위한 가짜 Clock 객체 생성
    @Mock
    private Clock clock;

    // 테스트할 실제 Service 객체 생성 및 Mock 의존성 주입
    @InjectMocks
    private EventServiceImpl eventService;

    @ParameterizedTest
    @ValueSource(strings = {"PATCH", "DELETE"})
    @DisplayName("이벤트를 먼저 잠그고 저장된 상점의 소유권을 확인한 후 변경한다")
    void lockBeforeWrite(String method) {
        LocalDateTime start = LocalDateTime.of(2030, 1, 1, 10, 0);
        SaleEvent event = SaleEvent.builder().storeId(7L).startAt(start).endAt(start.plusHours(1))
            .cancelDeadlineAt(start.plusHours(2)).allocationEndAt(start.plusHours(3)).build();
        when(eventMapper.findByIdForUpdate(5L)).thenReturn(Optional.of(event));
        var order = inOrder(eventMapper, storeService);

        if (method.equals("PATCH")) {
            var request = new UpdateEventRequest("수정", null, null, null, null, null, null);
            when(eventMapper.updateEvent(5L, request)).thenReturn(1);
            when(eventMapper.findDetailById(5L)).thenReturn(Optional.of(event));

            eventService.updateEvent(3L, 5L, request);

            order.verify(eventMapper).findByIdForUpdate(5L);
            order.verify(storeService).validateOwner(7L, 3L);
            order.verify(eventMapper).updateEvent(5L, request);
            order.verify(eventMapper).findDetailById(5L);
        } else {
            when(eventMapper.softDelete(5L)).thenReturn(1);

            eventService.deleteEvent(3L, 5L);

            order.verify(eventMapper).findByIdForUpdate(5L);
            order.verify(storeService).validateOwner(7L, 3L);
            order.verify(eventMapper).softDelete(5L);
        }
        verifyNoMoreInteractions(eventMapper, storeService);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "시작 시간이 종료 시간보다 늦은 경우, 18, 10",
        "시작 시간과 종료 시간이 같은 경우, 10, 10"
    })
    @DisplayName("잘못된 판매 기간으로 이벤트 등록 시 실패한다")
    void createEvent_invalidPeriod(
        String scenario,
        int startHour,
        int endHour
    ) {
        // Given : 테스트 데이터 생성
        Long userId = 1L;
        Long storeId = 10L;

        LocalDateTime startAt =
            LocalDateTime.of(2026, 12, 25, startHour, 0);

        LocalDateTime endAt =
            LocalDateTime.of(2026, 12, 25, endHour, 0);

        CreateEventRequest request = new CreateEventRequest(
            storeId,
            "크리스마스 한정 딸기 모찌",
            "선착순 판매",
            null,
            startAt,
            endAt,
            endAt.plusHours(2),
            endAt.plusHours(4)
        );

        // When : 이벤트 등록 시 예외 발생 검증
        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> eventService.createEvent(userId, request)
        );

        // Then : 예외 코드 검증
        assertEquals(
            EventErrorCode.INVALID_EVENT_PERIOD,
            exception.getErrorCode()
        );

        // 상점 소유권 검증이 호출되었는지 확인
        verify(storeService).validateOwner(storeId, userId);

        // 잘못된 판매 기간이므로 이벤트 Mapper가 호출되지 않아야 한다.
        verifyNoInteractions(eventMapper);
    }
}
