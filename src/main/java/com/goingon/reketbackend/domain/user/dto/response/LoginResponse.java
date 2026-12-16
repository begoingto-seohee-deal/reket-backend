package com.goingon.reketbackend.domain.user.dto.response;

/**
 * @param expiresIn Access 토큰 유효 기간(초)
 */
public record LoginResponse(
        String accessToken,
        String tokenType,
        long expiresIn
) {

    private static final String BEARER = "Bearer";

    public static LoginResponse bearer(String accessToken, long expiresIn) {
        return new LoginResponse(accessToken, BEARER, expiresIn);
    }
}
