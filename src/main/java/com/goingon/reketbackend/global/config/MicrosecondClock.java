package com.goingon.reketbackend.global.config;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * 마이크로초 아래 자리를 버리는 Clock. DB DATETIME(6)과 같은 정밀도라 Java에서 만든 시각과 저장된 시각이 항상 같다. (#70)
 * <p>
 * {@code Clock.tick(clock, Duration.ofNanos(1000))}은 instant()는 맞지만, 1ms보다 작은 단위에서 millis()가
 * 0으로 나누기(ArithmeticException)를 던지는 JDK 동작이 있어 직접 구현한다.
 */
public final class MicrosecondClock extends Clock {

    private final Clock source;

    public MicrosecondClock(Clock source) {
        this.source = Objects.requireNonNull(source);
    }

    @Override
    public ZoneId getZone() {
        return source.getZone();
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return new MicrosecondClock(source.withZone(zone));
    }

    @Override
    public Instant instant() {
        return source.instant().truncatedTo(ChronoUnit.MICROS);
    }

    @Override
    public long millis() {
        return source.millis();   // 밀리초는 마이크로초로 잘라도 같다
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof MicrosecondClock other && source.equals(other.source);
    }

    @Override
    public int hashCode() {
        return source.hashCode() ^ 0x5EED;
    }

    @Override
    public String toString() {
        return "MicrosecondClock[" + source + "]";
    }
}
