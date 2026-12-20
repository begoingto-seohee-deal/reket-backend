package com.goingon.reketbackend.global.security.jwt;

import java.time.Instant;

/**
 * 검증을 통과한 Access 토큰의 내용.
 *
 * @param tokenId   토큰 고유 ID (JWT jti). 블랙리스트 키로 쓴다.
 * @param expiresAt 만료 시각. 블랙리스트 TTL 계산에 쓴다.
 */
public record AccessTokenClaims(
        Long userId,
        String tokenId,
        Instant expiresAt
) {
}
