package com.goingon.reketbackend.domain.event.service;

import com.goingon.reketbackend.domain.event.dto.request.CreateEventRequest;
import com.goingon.reketbackend.domain.event.dto.request.UpdateEventRequest;
import com.goingon.reketbackend.domain.event.entity.SaleEvent;
import com.goingon.reketbackend.domain.event.exception.EventErrorCode;
import com.goingon.reketbackend.domain.event.mapper.EventMapper;
import com.goingon.reketbackend.domain.store.service.StoreService;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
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

    private static final LocalDateTime START = LocalDateTime.of(2030, 1, 1, 10, 0);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private EventServiceImpl eventService;

    @BeforeEach
    void setUp() {
        setTime(START.minusMinutes(20));
    }

    private void setTime(LocalDateTime now) {
        Clock clock = Clock.fixed(now.atZone(SEOUL).toInstant(), SEOUL);
        eventService = new EventServiceImpl(eventMapper, clock, storeService);
    }

    private SaleEvent lockedEvent() {
        SaleEvent event = SaleEvent.builder().storeId(7L).startAt(START).endAt(START.plusHours(1))
            .cancelDeadlineAt(START.plusHours(2)).allocationEndAt(START.plusHours(3)).build();
        when(eventMapper.findByIdForUpdate(5L)).thenReturn(Optional.of(event));
        return event;
    }

    @Test
    @DisplayName("빈 수정 요청은 잠금 전에 거절한다")
    void emptyUpdate() {
        var request = new UpdateEventRequest(null, null, null, null, null, null, null);
        var error = assertThrows(BusinessException.class, () -> eventService.updateEvent(3L, 5L, request));
        assertEquals(EventErrorCode.EMPTY_EVENT_UPDATE, error.getErrorCode());
        verifyNoInteractions(eventMapper, storeService);
    }

    @ParameterizedTest
    @CsvSource({"601, 1200", "600, 1200", "1200, 601", "1200, 600"})
    @DisplayName("기존 시작과 새 시작이 각각 10분 1초 또는 정확히 10분 남아 있으면 변경할 수 있다")
    void rescheduleBeforeStart(int remainingSeconds, int newLeadSeconds) {
        LocalDateTime now = START.minusSeconds(remainingSeconds);
        setTime(now);
        lockedEvent();
        LocalDateTime next = now.plusSeconds(newLeadSeconds);
        var request = new UpdateEventRequest(null, null, null, next, null, null, null);
        when(eventMapper.updateEvent(5L, request)).thenReturn(1);
        when(eventMapper.findDetailById(5L)).thenReturn(Optional.of(SaleEvent.builder().startAt(next).build()));

        assertEquals(next, eventService.updateEvent(3L, 5L, request).getStartAt());
        verify(eventMapper).updateEvent(5L, request);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 599})
    @DisplayName("새 시작 시각이 과거·현재 또는 9분 59초 후이면 거절한다")
    void rejectEarlyStart(int secondsFromNow) {
        lockedEvent();
        LocalDateTime next = START.minusMinutes(20).plusSeconds(secondsFromNow);
        var request = new UpdateEventRequest(null, null, null, next, null, null, null);

        var error = assertThrows(BusinessException.class, () -> eventService.updateEvent(3L, 5L, request));
        assertEquals(EventErrorCode.INVALID_EVENT_START_AT, error.getErrorCode());
        verify(eventMapper).findByIdForUpdate(5L);
        verifyNoMoreInteractions(eventMapper);
    }

    @ParameterizedTest
    @ValueSource(ints = {-599, -1, 0, 1})
    @DisplayName("기존 시작 9분 59초 전부터 정각과 이후까지 일정 연기와 삭제 모두 거절한다")
    void restrictNearStart(int elapsedSeconds) {
        setTime(START.plusSeconds(elapsedSeconds));
        lockedEvent();
        var request = new UpdateEventRequest("새 제목", null, null, START.plusMinutes(20), null, null, null);

        var update = assertThrows(BusinessException.class, () -> eventService.updateEvent(3L, 5L, request));
        var delete = assertThrows(BusinessException.class, () -> eventService.deleteEvent(3L, 5L));

        assertEquals(EventErrorCode.EVENT_UPDATE_RESTRICTED, update.getErrorCode());
        assertEquals(EventErrorCode.EVENT_DELETE_RESTRICTED, delete.getErrorCode());
        verify(eventMapper, org.mockito.Mockito.times(2)).findByIdForUpdate(5L);
        verifyNoMoreInteractions(eventMapper);
    }

    @ParameterizedTest
    @ValueSource(ints = {-599, 0, 1})
    @DisplayName("시작 10분 미만과 판매 시작 정각 및 이후에도 제목·설명·이미지 변경을 허용한다")
    void allowDisplayChanges(int elapsedSeconds) {
        setTime(START.plusSeconds(elapsedSeconds));
        SaleEvent event = lockedEvent();
        var request = new UpdateEventRequest("새 제목", "새 설명", "new.png", null, null, null, null);
        when(eventMapper.updateEvent(5L, request)).thenReturn(1);
        when(eventMapper.findDetailById(5L)).thenReturn(Optional.of(event));

        assertEquals(START, eventService.updateEvent(3L, 5L, request).getStartAt());
        verify(eventMapper).updateEvent(5L, request);
    }

    @ParameterizedTest
    @CsvSource({"PATCH, 1", "DELETE, 601", "DELETE, 600"})
    @DisplayName("잠금과 소유권 확인 후 제목은 시작 1초 전에도 수정하고 삭제는 10분 전까지 허용한다")
    void lockBeforeWrite(String method, int remainingSeconds) {
        setTime(START.minusSeconds(remainingSeconds));
        SaleEvent event = lockedEvent();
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

        // 시작 시각 검사(현재 + 10분)는 통과하도록 고정 시계(START 20분 전) 이후 날짜를 쓴다
        LocalDateTime startAt =
            LocalDateTime.of(2030, 1, 1, startHour, 0);

        LocalDateTime endAt =
            LocalDateTime.of(2030, 1, 1, endHour, 0);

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

    private CreateEventRequest createRequest(LocalDateTime startAt) {
        return new CreateEventRequest(10L, "크리스마스 한정 딸기 모찌", "선착순 판매", null,
            startAt, startAt.plusHours(1), startAt.plusHours(2), startAt.plusHours(3));
    }

    @Test
    @DisplayName("등록: 판매 시작이 현재 + 9분이면 INVALID_EVENT_START_AT으로 거절하고 저장하지 않는다")
    void createEvent_startTooEarly() {
        LocalDateTime now = START.minusMinutes(20);
        var request = createRequest(now.plusMinutes(9));

        var error = assertThrows(BusinessException.class, () -> eventService.createEvent(1L, request));

        assertEquals(EventErrorCode.INVALID_EVENT_START_AT, error.getErrorCode());
        verify(storeService).validateOwner(10L, 1L);
        verifyNoInteractions(eventMapper);
    }

    @ParameterizedTest(name = "현재 + {0}분")
    @ValueSource(ints = {10, 11})
    @DisplayName("등록: 판매 시작이 정확히 현재 + 10분이거나 그 이후면 등록한다")
    void createEvent_startAtOrAfterLead(int leadMinutes) {
        LocalDateTime now = START.minusMinutes(20);
        var request = createRequest(now.plusMinutes(leadMinutes));
        when(eventMapper.insert(any(SaleEvent.class))).thenReturn(1);

        eventService.createEvent(1L, request);

        verify(storeService).validateOwner(10L, 1L);
        verify(eventMapper).insert(any(SaleEvent.class));
    }

    @Test
    @DisplayName("등록: 시작 시각과 기간 순서가 모두 틀리면 시작 시각 오류를 먼저 알린다 (수정 API와 같은 순서)")
    void createEvent_startCheckedBeforePeriod() {
        LocalDateTime early = START.minusMinutes(20).plusMinutes(5);
        var request = new CreateEventRequest(10L, "제목", null, null,
            early, early.minusHours(1), early.plusHours(2), early.plusHours(3)); // 종료가 시작보다 이름

        var error = assertThrows(BusinessException.class, () -> eventService.createEvent(1L, request));

        assertEquals(EventErrorCode.INVALID_EVENT_START_AT, error.getErrorCode());
        verifyNoInteractions(eventMapper);
    }
}
