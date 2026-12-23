package com.goingon.reketbackend.domain.notification.controller;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.global.security.jwt.JwtProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 알림 API의 HTTP 계약: 인증, 권한, 상태 코드, 응답 형식, 정렬·페이지. 알림은 SQL로 직접 넣는다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class NotificationControllerTest {

    private static final LocalDateTime BASE = LocalDateTime.of(2026, 12, 23, 9, 0);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JwtProvider jwtProvider;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Long owner;
    private String ownerBearer;
    private String otherBearer;

    @BeforeEach
    void setUp() {
        owner = createUser("noti-api-owner@reket.com");
        Long other = createUser("noti-api-other@reket.com");
        ownerBearer = "Bearer " + jwtProvider.createAccessToken(owner);
        otherBearer = "Bearer " + jwtProvider.createAccessToken(other);
    }

    @Test
    @DisplayName("토큰이 없으면 목록·읽음·전체 읽음 모두 401")
    void requiresLogin() throws Exception {
        Long id = insertNotification(owner, BASE, null);

        mockMvc.perform(get("/api/v1/users/me/notifications")).andExpect(status().isUnauthorized());
        mockMvc.perform(patch("/api/v1/users/me/notifications/read-all")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/users/me/notifications/unread-count")).andExpect(status().isUnauthorized());
        mockMvc.perform(patch("/api/v1/notifications/{id}/read", id))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("내 알림만 최신순으로 페이지 단위로 준다. 같은 시각이면 나중에 만든 알림이 먼저다")
    void listNewestFirst() throws Exception {
        Long oldest = insertNotification(owner, BASE, BASE.plusMinutes(5));
        Long sameTimeFirst = insertNotification(owner, BASE.plusHours(1), null);
        Long sameTimeSecond = insertNotification(owner, BASE.plusHours(1), null);
        insertNotification(createUser("noti-api-third@reket.com"), BASE.plusHours(2), null);

        mockMvc.perform(get("/api/v1/users/me/notifications").param("size", "2")
                        .header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(2))
                .andExpect(jsonPath("$.data.content[0].notificationId").value(sameTimeSecond))
                .andExpect(jsonPath("$.data.content[1].notificationId").value(sameTimeFirst))
                .andExpect(jsonPath("$.data.content[0].type").value("ALLOCATION_RESERVED"))
                .andExpect(jsonPath("$.data.content[0].title").value("배정 알림"))
                .andExpect(jsonPath("$.data.content[0].content").value("배정 내용"))
                .andExpect(jsonPath("$.data.content[0].targetUrl").value("/mypage"))
                .andExpect(jsonPath("$.data.content[0].read").value(false))
                .andExpect(jsonPath("$.data.content[0].readAt").doesNotExist())
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.hasNext").value(true));

        mockMvc.perform(get("/api/v1/users/me/notifications").param("page", "2").param("size", "2")
                        .header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].notificationId").value(oldest))
                .andExpect(jsonPath("$.data.content[0].read").value(true))
                .andExpect(jsonPath("$.data.content[0].readAt").exists())
                .andExpect(jsonPath("$.data.hasNext").value(false));

        mockMvc.perform(get("/api/v1/users/me/notifications").header(HttpHeaders.AUTHORIZATION, otherBearer))
                .andExpect(jsonPath("$.data.totalElements").value(0));
    }

    @Test
    @DisplayName("page·size 범위를 벗어나면 400")
    void invalidPaging() throws Exception {
        mockMvc.perform(get("/api/v1/users/me/notifications").param("size", "101")
                        .header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/users/me/notifications").param("page", "0")
                        .header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("읽음 처리하면 read=true와 읽은 시각을 주고, 다시 보내도 처음 읽은 시각을 유지한다")
    void readIsIdempotent() throws Exception {
        Long id = insertNotification(owner, BASE, null);

        mockMvc.perform(patch("/api/v1/notifications/{id}/read", id).header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.notificationId").value(id))
                .andExpect(jsonPath("$.data.read").value(true))
                .andExpect(jsonPath("$.data.readAt").exists());
        LocalDateTime firstReadAt = readAt(id);
        assertThat(firstReadAt).isNotNull();

        mockMvc.perform(patch("/api/v1/notifications/{id}/read", id).header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.read").value(true));
        assertThat(readAt(id)).isEqualTo(firstReadAt);
    }

    @Test
    @DisplayName("남의 알림을 읽음 처리하면 403이고 읽음 상태가 바뀌지 않는다. 없는 알림은 404")
    void readOthersOrMissing() throws Exception {
        Long id = insertNotification(owner, BASE, null);

        mockMvc.perform(patch("/api/v1/notifications/{id}/read", id).header(HttpHeaders.AUTHORIZATION, otherBearer))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOTIFICATION_ACCESS_DENIED"));
        assertThat(readAt(id)).isNull();

        mockMvc.perform(patch("/api/v1/notifications/{id}/read", Long.MAX_VALUE)
                        .header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOTIFICATION_NOT_FOUND"));
    }

    @Test
    @DisplayName("전체 읽음은 내 안 읽은 알림만 읽음 처리하고 개수를 준다. 이미 읽은 알림 시각과 남의 알림은 그대로, 다시 보내면 0건")
    void readAll() throws Exception {
        LocalDateTime alreadyReadAt = BASE.plusMinutes(5);
        Long alreadyRead = insertNotification(owner, BASE, alreadyReadAt);
        Long unread1 = insertNotification(owner, BASE.plusHours(1), null);
        Long unread2 = insertNotification(owner, BASE.plusHours(2), null);
        Long othersUnread = insertNotification(createUser("noti-api-third@reket.com"), BASE, null);

        mockMvc.perform(patch("/api/v1/users/me/notifications/read-all").header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.readCount").value(2));

        assertThat(readAt(unread1)).isNotNull();
        assertThat(readAt(unread2)).isEqualTo(readAt(unread1));
        assertThat(readAt(alreadyRead)).isEqualTo(alreadyReadAt);
        assertThat(readAt(othersUnread)).isNull();

        mockMvc.perform(patch("/api/v1/users/me/notifications/read-all").header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.readCount").value(0));
    }

    @Test
    @DisplayName("안 읽은 개수는 내 알림 중 read_at이 없는 것만 세고, 읽음·전체 읽음을 하면 줄어든다")
    void unreadCount() throws Exception {
        Long unread1 = insertNotification(owner, BASE, null);
        insertNotification(owner, BASE.plusMinutes(1), null);
        insertNotification(owner, BASE.plusMinutes(2), null);
        insertNotification(owner, BASE.plusMinutes(3), BASE.plusMinutes(10));      // 이미 읽음
        insertNotification(createUser("noti-api-count@reket.com"), BASE, null);  // 남의 알림

        assertUnreadCount(ownerBearer, 3);
        assertUnreadCount(otherBearer, 0);

        mockMvc.perform(patch("/api/v1/notifications/{id}/read", unread1).header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isOk());
        assertUnreadCount(ownerBearer, 2);

        mockMvc.perform(patch("/api/v1/users/me/notifications/read-all").header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isOk());
        assertUnreadCount(ownerBearer, 0);
    }

    private void assertUnreadCount(String bearer, long expected) throws Exception {
        mockMvc.perform(get("/api/v1/users/me/notifications/unread-count").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.count").value(expected));
    }

    // ---- 도구 ----

    private Long createUser(String email) {
        User user = User.create(email, "{bcrypt}hashed", "알림", "010-0000-0000");
        userMapper.insert(user);
        return user.getUserId();
    }

    private Long insertNotification(Long userId, LocalDateTime createdAt, LocalDateTime readAt) {
        jdbcTemplate.update("""
                INSERT INTO notifications (user_id, type, title, content, target_url, read_at, created_at)
                VALUES (?, 'ALLOCATION_RESERVED', '배정 알림', '배정 내용', '/mypage', ?, ?)""",
                userId, readAt, createdAt);
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private LocalDateTime readAt(Long notificationId) {
        return jdbcTemplate.queryForObject("SELECT read_at FROM notifications WHERE notification_id = ?",
                LocalDateTime.class, notificationId);
    }
}
