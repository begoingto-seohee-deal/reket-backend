package com.goingon.reketbackend.global.security;

import com.goingon.reketbackend.global.exception.CommonErrorCode;
import com.goingon.reketbackend.global.security.jwt.JwtAuthenticationFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
@RequiredArgsConstructor
public class JsonAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final SecurityErrorResponseWriter errorResponseWriter;

    @Override
    public void commence(HttpServletRequest request,
                         HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        // 토큰 문제(401)와 인증 서비스 장애(503)를 구분해 프론트가 재로그인 대신 재시도를 안내하게 한다.
        boolean authServiceUnavailable =
                Boolean.TRUE.equals(request.getAttribute(JwtAuthenticationFilter.AUTH_SERVICE_UNAVAILABLE_ATTRIBUTE));
        errorResponseWriter.write(response,
                authServiceUnavailable ? CommonErrorCode.SERVICE_UNAVAILABLE : CommonErrorCode.UNAUTHORIZED);
    }
}
