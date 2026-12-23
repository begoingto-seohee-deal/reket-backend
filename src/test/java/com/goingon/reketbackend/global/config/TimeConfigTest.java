package com.goingon.reketbackend.global.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

class TimeConfigTest {

    private final Clock clock = new TimeConfig().clock();

    @Test
    @DisplayName("Clock은 Asia/Seoul이고 마이크로초 단위다 (DATETIME(6)과 같은 정밀도, 나노초 자리는 항상 0)")
    void microsecondPrecision() {
        assertThat(clock.getZone()).isEqualTo(TimeConfig.ZONE_ID);
        for (int i = 0; i < 1_000; i++) {
            Instant instant = clock.instant();
            assertThat(instant.getNano() % 1_000).isZero();
            LocalDateTime now = LocalDateTime.now(clock);
            assertThat(now).isEqualTo(now.truncatedTo(ChronoUnit.MICROS));
        }
    }

    @Test
    @DisplayName("나노초까지 있는 시계(예: Windows는 100ns 단위)도 마이크로초 아래 자리를 버린다")
    void truncatesNanosecondSource() {
        Clock nanoSource = Clock.fixed(Instant.parse("2026-12-23T01:00:00.123456789Z"), TimeConfig.ZONE_ID);

        Clock clock = new MicrosecondClock(nanoSource);

        assertThat(clock.instant()).isEqualTo(Instant.parse("2026-12-23T01:00:00.123456Z"));
        assertThat(LocalDateTime.now(clock)).isEqualTo(LocalDateTime.of(2026, 12, 23, 10, 0, 0, 123_456_000));
    }

    @Test
    @DisplayName("millis()도 정상 동작한다 (Clock.tick을 1µs로 쓰면 millis()가 0으로 나누기 예외를 던진다)")
    void millisWorks() {
        Clock nanoSource = Clock.fixed(Instant.parse("2026-12-23T01:00:00.123456789Z"), TimeConfig.ZONE_ID);

        assertThat(new MicrosecondClock(nanoSource).millis()).isEqualTo(nanoSource.millis());
        assertThat(clock.millis()).isPositive();
    }

    @Test
    @DisplayName("withZone은 같은 정밀도를 유지한다")
    void withZoneKeepsPrecision() {
        Clock utc = clock.withZone(java.time.ZoneOffset.UTC);

        assertThat(utc).isInstanceOf(MicrosecondClock.class);
        assertThat(utc.getZone()).isEqualTo(java.time.ZoneOffset.UTC);
        assertThat(utc.instant().getNano() % 1_000).isZero();
    }
}
