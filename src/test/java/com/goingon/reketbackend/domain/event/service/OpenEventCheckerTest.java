package com.goingon.reketbackend.domain.event.service;

import com.goingon.reketbackend.domain.event.mapper.EventMapper;
import com.goingon.reketbackend.domain.inventory.support.InventoryQuotaFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

class OpenEventCheckerTest extends InventoryQuotaFixture {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired
    private EventMapper eventMapper;
    private Long storeId;

    @BeforeEach
    void setUp() {
        jdbc.update("""
            UPDATE sale_events SET start_at = '2030-01-01', end_at = '2030-01-02',
                cancel_deadline_at = '2030-01-03', allocation_end_at = '2030-01-04'
            WHERE event_id = ?
            """, eventId);
        storeId = jdbc.queryForObject("SELECT store_id FROM sale_events WHERE event_id = ?", Long.class, eventId);
    }

    private boolean hasOpenEventsAt(String now, Long storeId) {
        Clock clock = Clock.fixed(LocalDateTime.parse(now).atZone(SEOUL).toInstant(), SEOUL);
        return new OpenEventCheckerImpl(eventMapper, clock).hasOpenEvents(storeId);
    }

    @ParameterizedTest(name = "{0}: {1} → {2}")
    @CsvSource({
        "판매 예정,             2029-12-31T00:00:00,        true",
        "판매 중,               2030-01-01T12:00:00,        true",
        "판매 종료·재배정 가능, 2030-01-03T12:00:00,        true",
        "마감 정각(배정 확정 시간 남음), 2030-01-04T00:00:00,        true",
        "마감 + 3시간(만료 정리 여유), 2030-01-04T03:00:00,        true",
        "마감 + 3시간 10분 1µs 전,     2030-01-04T03:09:59.999999, true",
        "마감 + 3시간 10분 정각,       2030-01-04T03:10:00,        false",
        "그 이후,                      2030-01-04T03:10:01,        false"
    })
    @DisplayName("재배정 마감 + 3시간 10분(배정 확정 3시간 + 만료 정리 10분) 전까지는 끝나지 않은 이벤트로 본다")
    void openUntilAllocationEnd(String name, String now, boolean expected) {
        assertThat(hasOpenEventsAt(now, storeId)).isEqualTo(expected);
    }

    @Test
    @DisplayName("삭제된 이벤트와 다른 상점의 이벤트는 세지 않는다")
    void ignoresDeletedAndOtherStores() {
        assertThat(hasOpenEventsAt("2030-01-01T12:00:00", -1L)).isFalse();

        jdbc.update("UPDATE sale_events SET is_deleted = TRUE WHERE event_id = ?", eventId);
        assertThat(hasOpenEventsAt("2030-01-01T12:00:00", storeId)).isFalse();
    }

    @Test
    @DisplayName("끝난 이벤트와 끝나지 않은 이벤트가 함께 있으면 true")
    void anyOpenEvent() {
        jdbc.update("""
            INSERT INTO sale_events(store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
            VALUES (?, '다음 판매', '2030-02-01', '2030-02-02', '2030-02-03', '2030-02-04')
            """, storeId);
        try {
            assertThat(hasOpenEventsAt("2030-01-10T00:00:00", storeId)).isTrue();
        } finally {
            jdbc.update("DELETE FROM sale_events WHERE store_id = ? AND event_id <> ?", storeId, eventId);
        }
    }
}
