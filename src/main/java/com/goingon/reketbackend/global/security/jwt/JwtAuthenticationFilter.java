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
import java.util.Optional;

/**
 * Authorization: Bearer 토큰이 유효하고 블랙리스트(로그아웃)에 없으면 principal을 userId(Long)로 설정한다.
 * 토큰이 없거나 유효하지 않으면 인증 없이 넘기고, 보호된 경로는 EntryPoint가 401로 응답한다.
 * 컨트롤러에서는 @AuthenticationPrincipal Long userId로 받는다.
 * <p>
 * 서블릿 필터로 중복 등록되지 않도록 빈으로 만들지 않고 SecurityConfig에서 생성한다.
 */
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtProvider jwtProvider;
    private final AccessTokenBlacklist blacklist;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        resolveBearerToken(request.getHeader(HttpHeaders.AUTHORIZATION))
                .flatMap(jwtProvider::parse)
                .filter(claims -> !blacklist.contains(claims.tokenId()))   // 로그아웃한 토큰 차단
                .ifPresent(claims -> SecurityContextHolder.getContext().setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(claims.userId(), null, List.of())));

        filterChain.doFilter(request, response);
    }

    /**
     * {@code Authorization: Bearer {token}} 헤더에서 토큰을 꺼낸다. 형식이 아니면 empty.
     */
    public static Optional<String> resolveBearerToken(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith(BEARER_PREFIX)) {
            return Optional.empty();
        }
        return Optional.of(authorizationHeader.substring(BEARER_PREFIX.length()));
    }
}
