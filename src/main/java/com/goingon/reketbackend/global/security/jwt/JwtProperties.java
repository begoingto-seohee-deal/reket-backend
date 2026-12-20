package com.goingon.reketbackend.global.security.jwt;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * @param secret                HS256 서명 키. UTF-8 기준 32바이트 이상 (환경변수 JWT_SECRET)
 * @param accessTokenExpiration  Access 토큰 유효 기간 (예: 30m). 숫자만 쓰면 밀리초로 해석된다.
 * @param refreshTokenExpiration Refresh 토큰 유효 기간 (예: 7d). Redis TTL로 쓴다.
 */
@ConfigurationProperties(prefix = "jwt")
public record JwtProperties(
        String secret,
        Duration accessTokenExpiration,
        Duration refreshTokenExpiration
) {
}
