package com.goingon.reketbackend.global.security.jwt;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Authorization: Bearer 토큰이 유효하면 principal을 userId(Long)로 설정한다.
 * 토큰이 없거나 유효하지 않으면 인증 없이 넘기고, 보호된 경로는 EntryPoint가 401로 응답한다.
 * 컨트롤러에서는 @AuthenticationPrincipal Long userId로 받는다.
 * <p>
 * 서블릿 필터로 중복 등록되지 않도록 빈으로 만들지 않고 SecurityConfig에서 생성한다.
 */
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtProvider jwtProvider;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);

        if (header != null && header.startsWith(BEARER_PREFIX)) {
            jwtProvider.parseUserId(header.substring(BEARER_PREFIX.length()))
                    .ifPresent(userId -> SecurityContextHolder.getContext().setAuthentication(
                            UsernamePasswordAuthenticationToken.authenticated(userId, null, List.of())));
        }

        filterChain.doFilter(request, response);
    }
}
