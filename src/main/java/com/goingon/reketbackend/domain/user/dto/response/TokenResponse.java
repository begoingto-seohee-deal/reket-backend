package com.goingon.reketbackend.domain.user.dto.response;

/**
 * 로그인·재발급 응답.
 *
 * @param expiresIn        Access 토큰 유효 기간(초)
 * @param refreshExpiresIn Refresh 토큰 유효 기간(초)
 */
public record TokenResponse(
        String accessToken,
        String tokenType,
        long expiresIn,
        String refreshToken,
        long refreshExpiresIn
) {

    private static final String BEARER = "Bearer";

    public static TokenResponse bearer(String accessToken, long expiresIn,
                                       String refreshToken, long refreshExpiresIn) {
        return new TokenResponse(accessToken, BEARER, expiresIn, refreshToken, refreshExpiresIn);
    }
}
