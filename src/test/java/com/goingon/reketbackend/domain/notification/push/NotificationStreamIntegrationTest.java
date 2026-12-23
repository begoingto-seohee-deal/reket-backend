package com.goingon.reketbackend.domain.notification.push;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.notification.service.NotificationService;
import com.goingon.reketbackend.domain.notification.service.NotificationService.AllocationReservedNotice;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.global.security.jwt.JwtProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 실제 서버에 HTTP로 SSE 연결해 확인한다 (5.6.6). 인증 필터·비동기 응답·커밋 후 전송을 실제 흐름 그대로 본다.
 * 알림을 실제로 커밋해야 해서 @Transactional 롤백을 쓰지 않고, 끝나면 만든 데이터를 지운다.
 * 전송은 운영처럼 알림 전송 전용 스레드에서 하고(#90), 테스트는 이벤트가 올 때까지 기다렸다가 확인한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "reket.notification.push-async=true")   // 운영과 같이 전송 전용 스레드로 보낸다 (#90)
class NotificationStreamIntegrationTest {

    private static final Duration WAIT = Duration.ofSeconds(5);

    @LocalServerPort
    private int port;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JwtProvider jwtProvider;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final HttpClient client = HttpClient.newHttpClient();
    private final List<Stream<String>> openStreams = new ArrayList<>();
    private Long userId;

    @BeforeEach
    void setUp() {
        User user = User.create("sse-" + UUID.randomUUID().toString().substring(0, 8) + "@reket.com",
                "{bcrypt}hashed", "실시간", "010-0000-0000");
        userMapper.insert(user);
        userId = user.getUserId();
    }

    @AfterEach
    void tearDown() {
        openStreams.forEach(Stream::close);
        jdbcTemplate.update("DELETE FROM notifications WHERE user_id = ?", userId);
        jdbcTemplate.update("DELETE FROM users WHERE user_id = ?", userId);
    }

    @Test
    @DisplayName("토큰 없이 구독하면 401")
    void requiresLogin() throws Exception {
        HttpResponse<String> response = client.send(request(null, null).build(), HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("UNAUTHORIZED");
    }

    @Test
    @DisplayName("구독하면 connected를 받고, 알림 저장이 커밋되면 id = notificationId인 notification 이벤트를 받는다")
    void pushAfterCommit() throws Exception {
        BlockingQueue<String> lines = connect(null);
        assertThat(nextEventName(lines)).isEqualTo("connected");

        transactionTemplate.executeWithoutResult(status -> notificationService.createAllocationReserved(notice()));
        Long notificationId = latestNotificationId();

        List<String> event = nextEvent(lines);
        assertThat(event).contains("id:" + notificationId, "event:notification");
        assertThat(String.join("\n", event)).contains("\"notificationId\":" + notificationId, "딸기 모찌");
    }

    @Test
    @DisplayName("알림 저장 트랜잭션이 롤백되면 보내지 않는다")
    void noPushOnRollback() throws Exception {
        BlockingQueue<String> lines = connect(null);
        assertThat(nextEventName(lines)).isEqualTo("connected");

        transactionTemplate.executeWithoutResult(status -> {
            notificationService.createAllocationReserved(notice());
            status.setRollbackOnly();
        });

        assertThat(lines.poll(1, TimeUnit.SECONDS)).isNull();
    }

    @Test
    @DisplayName("재연결할 때 Last-Event-ID를 보내면 그 뒤에 만든 알림을 오래된 순서로 먼저 받는다")
    void replayAfterLastEventId() throws Exception {
        for (int i = 0; i < 3; i++) {
            transactionTemplate.executeWithoutResult(status -> notificationService.createAllocationReserved(notice()));
        }
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT notification_id FROM notifications WHERE user_id = ? ORDER BY notification_id", Long.class, userId);

        BlockingQueue<String> lines = connect(ids.get(0));

        assertThat(nextEventName(lines)).isEqualTo("connected");
        assertThat(nextEvent(lines)).contains("id:" + ids.get(1));
        assertThat(nextEvent(lines)).contains("id:" + ids.get(2));
        assertThat(lines.poll(1, TimeUnit.SECONDS)).isNull();
    }

    @Test
    @DisplayName("놓친 알림이 최대 개수보다 많으면 최신 알림을 남기고 보낸다 (오래된 것이 빠지고 최신은 빠지지 않음)")
    void replayKeepsLatestWhenOverLimit() throws Exception {
        int limit = 100;   // NotificationServiceImpl.REPLAY_LIMIT
        for (int i = 0; i < limit + 5; i++) {
            jdbcTemplate.update("""
                    INSERT INTO notifications (user_id, type, title, content, created_at)
                    VALUES (?, 'ALLOCATION_RESERVED', '제목', '내용', ?)""", userId, LocalDateTime.of(2026, 12, 23, 9, 0));
        }
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT notification_id FROM notifications WHERE user_id = ? ORDER BY notification_id", Long.class, userId);
        long lastSeen = ids.get(0) - 1;   // 105개를 모두 놓친 상황

        BlockingQueue<String> lines = connect(lastSeen);

        assertThat(nextEventName(lines)).isEqualTo("connected");
        assertThat(nextEvent(lines)).as("가장 오래된 5개는 빠지고 6번째부터").contains("id:" + ids.get(5));
        List<String> last = null;
        for (int i = 1; i < limit; i++) {
            last = nextEvent(lines);
        }
        assertThat(last).as("마지막은 가장 최신 알림").contains("id:" + ids.getLast());
        assertThat(lines.poll(1, TimeUnit.SECONDS)).isNull();
    }

    @Test
    @DisplayName("다른 사용자의 알림은 받지 않는다")
    void onlyOwnNotifications() throws Exception {
        BlockingQueue<String> lines = connect(null);
        assertThat(nextEventName(lines)).isEqualTo("connected");

        User other = User.create("sse-other-" + UUID.randomUUID().toString().substring(0, 8) + "@reket.com",
                "{bcrypt}hashed", "다른", "010-0000-0000");
        userMapper.insert(other);
        try {
            transactionTemplate.executeWithoutResult(status -> notificationService.createAllocationReserved(
                    new AllocationReservedNotice(other.getUserId(), null, "남의 모찌", 1, LocalDateTime.now().plusHours(3))));
            assertThat(lines.poll(1, TimeUnit.SECONDS)).isNull();
        } finally {
            jdbcTemplate.update("DELETE FROM notifications WHERE user_id = ?", other.getUserId());
            jdbcTemplate.update("DELETE FROM users WHERE user_id = ?", other.getUserId());
        }
    }

    // ---- 도구 ----

    private AllocationReservedNotice notice() {
        return new AllocationReservedNotice(userId, null, "딸기 모찌", 1, LocalDateTime.of(2026, 12, 23, 12, 0));
    }

    private HttpRequest.Builder request(String bearer, Long lastEventId) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/v1/users/me/notifications/stream"))
                .header("Accept", "text/event-stream")
                .GET();
        if (bearer != null) {
            builder.header("Authorization", bearer);
        }
        if (lastEventId != null) {
            builder.header("Last-Event-ID", String.valueOf(lastEventId));
        }
        return builder;
    }

    /** 연결하고 받은 줄을 백그라운드에서 큐에 쌓는다. 빈 줄은 이벤트 구분자, ':'로 시작하는 줄은 heartbeat 주석이다. */
    private BlockingQueue<String> connect(Long lastEventId) throws Exception {
        HttpResponse<Stream<String>> response = client.send(
                request("Bearer " + jwtProvider.createAccessToken(userId), lastEventId).build(),
                HttpResponse.BodyHandlers.ofLines());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("text/event-stream"));
        BlockingQueue<String> lines = new LinkedBlockingQueue<>();
        Stream<String> body = response.body();
        openStreams.add(body);
        Thread reader = new Thread(() -> {
            try {
                body.filter(line -> !line.startsWith(":")).forEach(lines::add);
            } catch (RuntimeException ignored) {
                // 테스트가 끝나 스트림을 닫으면 여기로 온다
            }
        });
        reader.setDaemon(true);
        reader.start();
        return lines;
    }

    /** 다음 이벤트 한 개의 줄들 (빈 줄 전까지) */
    private List<String> nextEvent(BlockingQueue<String> lines) throws InterruptedException {
        List<String> event = new ArrayList<>();
        while (true) {
            String line = lines.poll(WAIT.toMillis(), TimeUnit.MILLISECONDS);
            assertThat(line).as("이벤트를 기다리다 시간 초과").isNotNull();
            if (line.isEmpty()) {
                if (!event.isEmpty()) {
                    return event;
                }
                continue;
            }
            event.add(line);
        }
    }

    private String nextEventName(BlockingQueue<String> lines) throws InterruptedException {
        return nextEvent(lines).stream()
                .filter(line -> line.startsWith("event:"))
                .map(line -> line.substring("event:".length()))
                .findFirst()
                .orElse(null);
    }

    private Long latestNotificationId() {
        return jdbcTemplate.queryForObject("SELECT MAX(notification_id) FROM notifications WHERE user_id = ?",
                Long.class, userId);
    }
}
