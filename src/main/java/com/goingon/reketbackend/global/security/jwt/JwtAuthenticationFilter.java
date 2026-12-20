package com.goingon.reketbackend.global.security.jwt;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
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
@Slf4j
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    /**
     * 블랙리스트를 확인하지 못했음(Redis 장애)을 표시하는 요청 속성.
     * 보호된 API는 JsonAuthenticationEntryPoint가 이 표시를 보고 401 대신 503으로 응답한다.
     */
    public static final String AUTH_SERVICE_UNAVAILABLE_ATTRIBUTE =
            JwtAuthenticationFilter.class.getName() + ".AUTH_SERVICE_UNAVAILABLE";

    private final JwtProvider jwtProvider;
    private final AccessTokenBlacklist blacklist;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        resolveBearerToken(request.getHeader(HttpHeaders.AUTHORIZATION))
                .flatMap(jwtProvider::parse)
                .ifPresent(claims -> authenticateIfNotBlacklisted(request, claims));

        filterChain.doFilter(request, response);
    }

    /**
     * 로그아웃한 토큰(블랙리스트)이 아니면 인증한다.
     * Redis 장애로 확인할 수 없으면 통과시키지 않고(안전 우선) 장애 표시만 남긴다.
     * 공개 API는 인증 없이 그대로 동작하고, 보호된 API는 503이 된다.
     */
    private void authenticateIfNotBlacklisted(HttpServletRequest request, AccessTokenClaims claims) {
        try {
            if (blacklist.contains(claims.tokenId())) {
                return;
            }
        } catch (DataAccessException e) {
            log.error("Access 토큰 블랙리스트 확인 실패 (Redis): {}", e.getMessage());
            request.setAttribute(AUTH_SERVICE_UNAVAILABLE_ATTRIBUTE, Boolean.TRUE);
            return;
        }
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(claims.userId(), null, List.of()));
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
