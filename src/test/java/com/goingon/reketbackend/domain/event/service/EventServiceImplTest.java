package com.goingon.reketbackend.domain.event.service;

import com.goingon.reketbackend.domain.event.dto.request.CreateEventRequest;
import com.goingon.reketbackend.domain.event.exception.EventErrorCode;
import com.goingon.reketbackend.domain.event.mapper.EventMapper;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class EventServiceImplTest {

    // 실제 DB에 접근하지 않는 가짜 Mapper 객체 생성
    @Mock
    private EventMapper eventMapper;

    // 테스트할 실제 Service 객체 생성 및 Mock 의존성 주입
    @InjectMocks
    private EventServiceImpl eventService;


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

        // Given : 전달받은 시간으로 테스트 데이터 생성
        LocalDateTime startAt =
            LocalDateTime.of(2026, 12, 25, startHour, 0);

        LocalDateTime endAt =
            LocalDateTime.of(2026, 12, 25, endHour, 0);

        CreateEventRequest request = new CreateEventRequest(
            1L,
            "크리스마스 한정 딸기 모찌",
            "선착순 판매",
            null,
            startAt,
            endAt,
            startAt.plusHours(2),
            startAt.plusHours(4)
        );

        // When : 예외 발생 검증
        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> eventService.createEvent(1L, request)
        );

        // Then : 예외 코드 검증
        assertEquals(
            EventErrorCode.INVALID_EVENT_PERIOD,
            exception.getErrorCode()
        );

        // DB 접근이 발생하지 않았는지 검증
        verifyNoInteractions(eventMapper);
    }
}
