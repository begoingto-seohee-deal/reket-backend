package com.goingon.reketbackend.global.time;

/**
 * 서버 기준 현재 시각.
 *
 * @param epochMillis 1970-01-01T00:00:00Z부터의 밀리초 (시간대와 무관한 절대 시각)
 * @param zone        서버 기준 시간대 (화면 표시용)
 */
public record ServerTimeResponse(
        long epochMillis,
        String zone
) {
}
