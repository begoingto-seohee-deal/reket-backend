package com.goingon.reketbackend.global.security;

import com.goingon.reketbackend.global.security.jwt.AccessTokenBlacklist;
import com.goingon.reketbackend.global.security.jwt.JwtAuthenticationFilter;
import com.goingon.reketbackend.global.security.jwt.JwtProperties;
import com.goingon.reketbackend.global.security.jwt.JwtProvider;
import jakarta.servlet.DispatcherType;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
@EnableConfigurationProperties(JwtProperties.class)
@RequiredArgsConstructor
public class SecurityConfig {

    private static final String[] PUBLIC_PATHS = {
            "/api/v1/auth/**",
            "/swagger-ui/**",
            "/swagger-ui.html",
            "/v3/api-docs/**",
            // Actuator는 별도 관리 포트(management.server.port, 기본 9090)에만 등록된다(#96). 서비스 포트에는
            // 엔드포인트가 없어 404가 되므로 여기서 허용해도 밖으로 열리지 않는다. 관리 포트는 운영에서 외부에 열지 않는다.
            // 관리 포트를 지정하지 않거나 서비스 포트와 같게 주면 지표가 공개되므로 앱이 뜨지 않게 막는다(ManagementPortGuard).
            "/actuator/**",
            "/error"
    };

    // 구매자도 보는 조회 API. GET만 공개하고 등록·수정·삭제는 인증이 필요하다.
    private static final String[] PUBLIC_GET_PATHS = {
            "/api/v1/time",
            "/api/v1/categories",
            "/api/v1/stores",
            "/api/v1/stores/*",
            "/api/v1/events",
            "/api/v1/events/{eventId}",
            "/api/v1/events/{eventId}/products",
            "/api/v1/products/{productId}"
    };

    private final JsonAuthenticationEntryPoint authenticationEntryPoint;
    private final JsonAccessDeniedHandler accessDeniedHandler;
    private final JwtProvider jwtProvider;
    private final AccessTokenBlacklist accessTokenBlacklist;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // 비동기 응답(SSE 등)의 이어지는 디스패치. 첫 요청에서 이미 인증·인가를 통과했고,
                        // JWT 필터는 비동기 디스패치에서 다시 돌지 않아 여기서 막으면 연결 종료 때마다 AccessDenied가 난다.
                        .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                        .requestMatchers(PUBLIC_PATHS).permitAll()
                        .requestMatchers(HttpMethod.GET, PUBLIC_GET_PATHS).permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(exception -> exception
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .addFilterBefore(new JwtAuthenticationFilter(jwtProvider, accessTokenBlacklist),
                        UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
