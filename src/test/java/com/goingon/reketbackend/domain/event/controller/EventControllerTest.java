package com.goingon.reketbackend.domain.event.controller;

import com.goingon.reketbackend.domain.inventory.support.InventoryQuotaFixture;
import com.goingon.reketbackend.global.security.jwt.JwtProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
class EventControllerTest extends InventoryQuotaFixture {

    private static final String LIST = "/api/v1/events";
    private static final String ITEM = LIST + "/{eventId}";
    private final String title = UUID.randomUUID().toString();
    private MockMvc mvc;
    private String owner;

    @BeforeEach
    void setUp(@Autowired MockMvc mvc, @Autowired JwtProvider jwt) {
        this.mvc = mvc;
        owner = "Bearer " + jwt.createAccessToken(userId);
        jdbc.update("""
            UPDATE sale_events SET title = ?, description = '기존 설명', image_url = 'old.png',
                start_at = '2099-01-01', end_at = '2099-01-02',
                cancel_deadline_at = '2099-01-03', allocation_end_at = '2099-01-04'
            WHERE event_id = ?
            """, title, eventId);
    }

    @Test
    @DisplayName("제목과 종료 시각만 수정하면 다른 필드는 보존되고 취소 기한과 같은 종료 시각은 허용한다")
    void partialUpdate() throws Exception {
        var before = snapshot();

        mvc.perform(change("""
                {"title":"새 제목","endAt":"2099-01-03T00:00:00"}
                """).header(HttpHeaders.AUTHORIZATION, owner))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.eventId").value(equalTo(eventId), Long.class))
            .andExpect(jsonPath("$.data.title").value("새 제목"))
            .andExpect(jsonPath("$.data.description").value("기존 설명"))
            .andExpect(jsonPath("$.data.imageUrl").value("old.png"))
            .andExpect(jsonPath("$.data.endAt").value("2099-01-03T00:00:00"));

        var after = snapshot();
        assertThat(after.get("title")).isEqualTo("새 제목");
        assertThat(after.get("end_at")).isEqualTo(before.get("cancel_deadline_at"));
        before.remove("title");
        before.remove("end_at");
        assertThat(after).containsAllEntriesOf(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"startAt\":\"2099-01-02T00:00:00\"}",
        "{\"endAt\":\"2099-01-03T00:00:01\"}",
        "{\"cancelDeadlineAt\":\"2099-01-04T00:00:01\"}",
        "{\"allocationEndAt\":\"2099-01-02T00:00:00\"}"
    })
    @DisplayName("요청한 시각이 기존 일정과 충돌하면 변경 없이 400을 반환한다")
    void invalidPeriod(String body) throws Exception {
        var before = snapshot();
        error(change(body).header(HttpHeaders.AUTHORIZATION, owner), 400, "INVALID_EVENT_PERIOD");
        assertThat(snapshot()).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"title\":null}"})
    @DisplayName("수정할 필드가 없는 요청은 400 EMPTY_EVENT_UPDATE로 거절한다")
    void emptyUpdate(String body) throws Exception {
        var before = snapshot();
        error(change(body).header(HttpHeaders.AUTHORIZATION, owner), 400, "EMPTY_EVENT_UPDATE");
        assertThat(snapshot()).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"title\":\"   \"}", "{\"title\":\"\"}"})
    @DisplayName("공백 또는 빈 제목은 400 INVALID_INPUT으로 거절한다")
    void invalidInput(String body) throws Exception {
        var before = snapshot();
        error(change(body).header(HttpHeaders.AUTHORIZATION, owner), 400, "INVALID_INPUT");
        assertThat(snapshot()).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PATCH", "DELETE"})
    @Transactional
    @DisplayName("미인증 요청은 401, 타인의 변경 요청은 403으로 거절한다")
    void rejectUnauthorized(String method, @Autowired JwtProvider jwt) throws Exception {
        jdbc.update("""
            INSERT INTO users(email, password, name, phone_number) VALUES (?, 'unused', '다른 사용자', '01012345678')
            """, UUID.randomUUID() + "@example.test");
        String other = "Bearer " + jwt.createAccessToken(jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class));
        var before = snapshot();

        error(write(method), 401, "UNAUTHORIZED");
        error(write(method).header(HttpHeaders.AUTHORIZATION, other), 403, "STORE_ACCESS_DENIED");
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    @DisplayName("논리 삭제 후 목록·건수·상세에서 제외하고 재삭제와 수정을 거절한다")
    void softDelete() throws Exception {
        mvc.perform(get(LIST).param("keyword", title))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.totalElements").value(1))
            .andExpect(jsonPath("$.data.content[0].eventId").value(equalTo(eventId), Long.class));

        mvc.perform(delete(ITEM, eventId).header(HttpHeaders.AUTHORIZATION, owner))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true));

        assertThat(jdbc.queryForObject("SELECT is_deleted FROM sale_events WHERE event_id = ?",
            Boolean.class, eventId)).isTrue();
        mvc.perform(get(LIST).param("keyword", title))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.totalElements").value(0))
            .andExpect(jsonPath("$.data.content").isEmpty());
        assertNotFound(eventId);
    }

    @Test
    @DisplayName("존재하지 않는 이벤트의 상세 조회·수정·삭제는 404로 응답한다")
    void missingEvent() throws Exception {
        long missing = jdbc.queryForObject("SELECT MAX(event_id) + 1 FROM sale_events", Long.class);
        assertNotFound(missing);
    }

    @ParameterizedTest
    @ValueSource(strings = {"startAt", "endAt", "cancelDeadlineAt", "allocationEndAt"})
    @DisplayName("시작한 이벤트의 일정 필드가 포함되면 제목까지 변경하지 않고 409를 반환한다")
    void rejectScheduleAfterStart(String field) throws Exception {
        startSale();
        var before = snapshot();
        String body = """
            {"title":"새 제목","%s":"2099-01-02T00:00:00"}
            """.formatted(field);

        error(change(body).header(HttpHeaders.AUTHORIZATION, owner), 409, "EVENT_UPDATE_RESTRICTED");
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    @DisplayName("판매 중에는 제목·설명·이미지를 수정할 수 있지만 삭제는 409로 거절한다")
    void allowDisplayOnlyAfterStart() throws Exception {
        startSale();
        mvc.perform(change("""
                {"title":"새 제목","description":"새 설명","imageUrl":"new.png"}
                """).header(HttpHeaders.AUTHORIZATION, owner))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.title").value("새 제목"))
            .andExpect(jsonPath("$.data.description").value("새 설명"))
            .andExpect(jsonPath("$.data.imageUrl").value("new.png"));

        var updated = snapshot();
        error(delete(ITEM, eventId).header(HttpHeaders.AUTHORIZATION, owner), 409, "EVENT_DELETE_RESTRICTED");
        assertThat(snapshot()).isEqualTo(updated);
    }

    @Test
    @DisplayName("판매 예정 이벤트의 시작 시각을 과거로 바꾸면 400을 반환한다")
    void rejectPastStart() throws Exception {
        var before = snapshot();
        error(change("{\"startAt\":\"2000-01-01T00:00:00\"}").header(HttpHeaders.AUTHORIZATION, owner),
            400, "INVALID_EVENT_START_AT");
        assertThat(snapshot()).isEqualTo(before);
    }

    private void startSale() {
        jdbc.update("UPDATE sale_events SET start_at = '2000-01-01' WHERE event_id = ?", eventId);
    }

    private void assertNotFound(long id) throws Exception {
        error(get(ITEM, id), 404, "EVENT_NOT_FOUND");
        error(patch(ITEM, id).contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"변경\"}")
            .header(HttpHeaders.AUTHORIZATION, owner), 404, "EVENT_NOT_FOUND");
        error(delete(ITEM, id).header(HttpHeaders.AUTHORIZATION, owner), 404, "EVENT_NOT_FOUND");
    }

    private MockHttpServletRequestBuilder write(String method) {
        return method.equals("PATCH") ? change("{\"title\":\"변경\"}") : delete(ITEM, eventId);
    }

    private MockHttpServletRequestBuilder change(String body) {
        return patch(ITEM, eventId).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private void error(MockHttpServletRequestBuilder request, int expected, String code) throws Exception {
        mvc.perform(request)
            .andExpect(status().is(expected))
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.code").value(code))
            .andExpect(jsonPath("$.message").isNotEmpty());
    }

    private Map<String, Object> snapshot() {
        return jdbc.queryForMap("""
            SELECT store_id, title, description, image_url, start_at, end_at,
                   cancel_deadline_at, allocation_end_at, is_deleted
            FROM sale_events WHERE event_id = ?
            """, eventId);
    }
}
