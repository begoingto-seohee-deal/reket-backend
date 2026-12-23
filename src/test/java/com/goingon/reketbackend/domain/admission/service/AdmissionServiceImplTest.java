package com.goingon.reketbackend.domain.admission.service;

import com.goingon.reketbackend.domain.admission.config.AdmissionProperties;
import com.goingon.reketbackend.domain.admission.exception.AdmissionErrorCode;
import com.goingon.reketbackend.domain.admission.store.AdmissionQueueStore;
import com.goingon.reketbackend.domain.admission.store.AdmissionQueueStore.AdmitResult;
import com.goingon.reketbackend.domain.admission.store.AdmissionQueueStore.QueueState;
import com.goingon.reketbackend.domain.event.dto.response.EventDetailResponse;
import com.goingon.reketbackend.domain.event.service.EventService;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 접속 대기열 서비스 단위 테스트. 실제 Redis로 재현하기 어려운 경합만 mock으로 확인한다.
 */
class AdmissionServiceImplTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private static final Long EVENT_ID = 1L;
    private static final Long USER_ID = 10L;

    private AdmissionQueueStore queueStore;
    private AdmissionServiceImpl admissionService;

    @BeforeEach
    void setUp() {
        queueStore = mock(AdmissionQueueStore.class);
        EventService eventService = mock(EventService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-24T11:00:00Z"), ZONE);
        LocalDateTime now = LocalDateTime.now(clock);
        given(eventService.getEventDetail(EVENT_ID)).willReturn(EventDetailResponse.builder()
                .eventId(EVENT_ID).startAt(now.minusHours(1)).endAt(now.plusHours(1)).build());
        AdmissionProperties properties =
                new AdmissionProperties(true, 100, Duration.ofMinutes(5), Duration.ofSeconds(90), 1000);
        admissionService = new AdmissionServiceImpl(queueStore, eventService, properties, clock);
    }

    @Test
    @DisplayName("주문 입장 확인: 설정이 꺼져 있으면 Redis를 읽지 않고 통과한다")
    void validateSkipsWhenDisabled() {
        AdmissionServiceImpl disabled = new AdmissionServiceImpl(queueStore, mock(EventService.class),
                new AdmissionProperties(false, 100, Duration.ofMinutes(5), Duration.ofSeconds(90), 1000),
                Clock.systemUTC());

        disabled.validateAdmission(EVENT_ID, USER_ID);

        verifyNoInteractions(queueStore);
    }

    @Test
    @DisplayName("주문 입장 확인: 입장해 있지 않으면 403 ADMISSION_REQUIRED")
    void validateRejectsWhenNotAdmitted() {
        given(queueStore.isAdmitted(eq(EVENT_ID), eq(USER_ID), anyLong())).willReturn(false);

        assertThatThrownBy(() -> admissionService.validateAdmission(EVENT_ID, USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(AdmissionErrorCode.ADMISSION_REQUIRED);
    }

    @Test
    @DisplayName("줄을 선 직후 입장 처리 사이에 다른 탭에서 나가면 500이 아니라 404 ADMISSION_NOT_ENTERED (#106 리뷰)")
    void leaveDuringEnterIsNotEntered() {
        given(queueStore.enter(eq(EVENT_ID), eq(USER_ID), anyLong(), anyLong()))
                .willReturn(new QueueState("WAITING", 1L, 1L, null));
        given(queueStore.admit(eq(EVENT_ID), anyLong(), anyInt(), anyLong(), anyLong(), anyInt(), anyLong()))
                .willReturn(new AdmitResult(0, 0));
        // 다시 읽었을 때는 이미 나간 상태
        given(queueStore.status(eq(EVENT_ID), eq(USER_ID), anyLong()))
                .willReturn(new QueueState("NOT_ENTERED", null, null, null));

        assertThatThrownBy(() -> admissionService.enter(EVENT_ID, USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(AdmissionErrorCode.ADMISSION_NOT_ENTERED);
    }
}
