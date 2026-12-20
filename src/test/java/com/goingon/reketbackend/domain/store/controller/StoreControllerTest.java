package com.goingon.reketbackend.domain.store.controller;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.store.entity.Store;
import com.goingon.reketbackend.domain.store.mapper.StoreMapper;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.global.security.jwt.JwtProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 상점 API 통합 테스트. 카테고리는 02-seed.sql 값(1 = 디저트·베이커리, 2 = 식품)을 사용한다.
 * 각 테스트는 @Transactional로 끝나면 롤백된다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class StoreControllerTest {

    private static final String STORES_URL = "/api/v1/stores";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private StoreMapper storeMapper;

    @Autowired
    private JwtProvider jwtProvider;

    private Long ownerId;
    private String ownerBearer;
    private String otherBearer;

    @BeforeEach
    void setUp() {
        User owner = User.create("owner@reket.com", "{bcrypt}hashed", "판매자", "010-1111-1111");
        User other = User.create("other@reket.com", "{bcrypt}hashed", "다른사람", "010-2222-2222");
        userMapper.insert(owner);
        userMapper.insert(other);
        ownerId = owner.getUserId();
        ownerBearer = "Bearer " + jwtProvider.createAccessToken(owner.getUserId());
        otherBearer = "Bearer " + jwtProvider.createAccessToken(other.getUserId());
    }

    private static String body(int categoryId, String name, String imageUrl, String phoneNumber,
                               String email, String businessRegistrationNumber) {
        return """
                {"categoryId":%d,"name":"%s","description":"수제 모찌 전문점","imageUrl":%s,
                 "phoneNumber":"%s","email":%s,"businessRegistrationNumber":"%s"}
                """.formatted(categoryId, name,
                imageUrl == null ? "null" : "\"" + imageUrl + "\"",
                phoneNumber,
                email == null ? "null" : "\"" + email + "\"",
                businessRegistrationNumber);
    }

    private static String validBody(String name) {
        return body(1, name, "https://cdn.reket.com/store.png", "02-123-4567", "store@reket.com", "123-45-67890");
    }

    private Long saveStore(Long userId, int categoryId, String name) {
        Store store = Store.create(userId, categoryId, name, null, null, "02-123-4567", null, "123-45-67890");
        storeMapper.insert(store);
        return store.getStoreId();
    }

    @Test
    @DisplayName("상점을 등록하면 201과 상점 정보를 반환하고 로그인 사용자가 소유자가 된다")
    void register() throws Exception {
        mockMvc.perform(post(STORES_URL)
                        .header(HttpHeaders.AUTHORIZATION, ownerBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody("모찌 상점")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.storeId").isNumber())
                .andExpect(jsonPath("$.data.categoryId").value(1))
                .andExpect(jsonPath("$.data.name").value("모찌 상점"))
                .andExpect(jsonPath("$.data.imageUrl").value("https://cdn.reket.com/store.png"))
                .andExpect(jsonPath("$.data.businessRegistrationNumber").value("123-45-67890"))
                .andExpect(jsonPath("$.data.createdAt").isNotEmpty());

        assertThat(storeMapper.findAllByUserId(ownerId))
                .singleElement()
                .extracting(Store::getName)
                .isEqualTo("모찌 상점");
    }

    @Test
    @DisplayName("선택 항목(설명, 이미지, 이메일) 없이도 등록할 수 있다")
    void registerWithoutOptionalFields() throws Exception {
        mockMvc.perform(post(STORES_URL)
                        .header(HttpHeaders.AUTHORIZATION, ownerBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"categoryId":2,"name":"최소 상점","phoneNumber":"010-1234-5678",
                                 "businessRegistrationNumber":"123-45-67890"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.description").doesNotExist())
                .andExpect(jsonPath("$.data.email").doesNotExist());
    }

    @Test
    @DisplayName("한 사용자가 상점을 여러 개 등록할 수 있다")
    void registerMultipleStores() throws Exception {
        for (String name : new String[]{"첫 번째 상점", "두 번째 상점"}) {
            mockMvc.perform(post(STORES_URL)
                            .header(HttpHeaders.AUTHORIZATION, ownerBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validBody(name)))
                    .andExpect(status().isCreated());
        }

        assertThat(storeMapper.findAllByUserId(ownerId)).hasSize(2);
    }

    @Test
    @DisplayName("토큰 없이 등록하면 401 UNAUTHORIZED를 반환한다")
    void registerWithoutToken() throws Exception {
        mockMvc.perform(post(STORES_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody("모찌 상점")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("없는 카테고리로 등록하면 404 CATEGORY_NOT_FOUND를 반환한다")
    void registerUnknownCategory() throws Exception {
        mockMvc.perform(post(STORES_URL)
                        .header(HttpHeaders.AUTHORIZATION, ownerBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(999, "모찌 상점", null, "02-123-4567", null, "123-45-67890")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CATEGORY_NOT_FOUND"));

        assertThat(storeMapper.findAllByUserId(ownerId)).isEmpty();
    }

    @ParameterizedTest(name = "{6}")
    @DisplayName("입력값이 올바르지 않으면 400 INVALID_INPUT을 반환한다")
    @CsvSource(delimiter = '|', value = {
            "0 | 모찌 상점 | https://a.com/a.png | 02-123-4567 | a@reket.com | 123-45-67890 | categoryId",
            "1 | ''       | https://a.com/a.png | 02-123-4567 | a@reket.com | 123-45-67890 | name",
            "1 | 모찌 상점 | ftp://a.com/a.png   | 02-123-4567 | a@reket.com | 123-45-67890 | imageUrl",
            "1 | 모찌 상점 | https://a.com/a.png | 0212345678  | a@reket.com | 123-45-67890 | phoneNumber",
            "1 | 모찌 상점 | https://a.com/a.png | 02-123-4567 | not-email   | 123-45-67890 | email",
            "1 | 모찌 상점 | https://a.com/a.png | 02-123-4567 | a@reket.com | 1234567890   | businessRegistrationNumber"
    })
    void registerInvalidInput(int categoryId, String name, String imageUrl, String phoneNumber, String email,
                              String businessRegistrationNumber, String invalidField) throws Exception {
        mockMvc.perform(post(STORES_URL)
                        .header(HttpHeaders.AUTHORIZATION, ownerBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(categoryId, name, imageUrl, phoneNumber, email, businessRegistrationNumber)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value(startsWith(invalidField + ":")));
    }

    @Test
    @DisplayName("인증 없이 상점 상세를 조회한다")
    void getStore() throws Exception {
        Long storeId = saveStore(ownerId, 1, "모찌 상점");

        mockMvc.perform(get(STORES_URL + "/" + storeId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.storeId").value(storeId))
                .andExpect(jsonPath("$.data.name").value("모찌 상점"));
    }

    @Test
    @DisplayName("없거나 삭제된 상점을 조회하면 404 STORE_NOT_FOUND를 반환한다")
    void getStoreNotFound() throws Exception {
        Long storeId = saveStore(ownerId, 1, "삭제될 상점");
        storeMapper.softDelete(storeId);

        mockMvc.perform(get(STORES_URL + "/" + storeId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("STORE_NOT_FOUND"));
        mockMvc.perform(get(STORES_URL + "/" + Long.MAX_VALUE))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("인증 없이 목록을 최신순·페이지 단위로 조회하고 삭제된 상점은 제외한다")
    void getStores() throws Exception {
        saveStore(ownerId, 1, "상점1");
        saveStore(ownerId, 1, "상점2");
        saveStore(ownerId, 2, "상점3");
        Long deleted = saveStore(ownerId, 1, "삭제된 상점");
        storeMapper.softDelete(deleted);

        mockMvc.perform(get(STORES_URL).param("page", "1").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[*].name").value(contains("상점3", "상점2")))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(2))
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.totalPages").value(2))
                .andExpect(jsonPath("$.data.hasNext").value(true));

        mockMvc.perform(get(STORES_URL).param("page", "2").param("size", "2"))
                .andExpect(jsonPath("$.data.content[*].name").value(contains("상점1")))
                .andExpect(jsonPath("$.data.hasNext").value(false));
    }

    @Test
    @DisplayName("카테고리로 목록을 거르면 목록과 전체 개수가 같은 조건으로 계산된다")
    void getStoresByCategory() throws Exception {
        saveStore(ownerId, 1, "디저트1");
        saveStore(ownerId, 2, "식품1");
        saveStore(ownerId, 2, "식품2");

        mockMvc.perform(get(STORES_URL).param("categoryId", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[*].name").value(contains("식품2", "식품1")))
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(20));
    }

    @ParameterizedTest(name = "{0}={1}")
    @DisplayName("페이지 조건이 올바르지 않으면 400 INVALID_INPUT을 반환한다")
    @CsvSource({"page, 0", "size, 0", "size, 101", "categoryId, 0"})
    void getStoresInvalidPage(String param, String value) throws Exception {
        mockMvc.perform(get(STORES_URL).param(param, value))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value(startsWith(param + ":")));
    }

    @Test
    @DisplayName("내 상점 목록은 로그인 사용자의 상점만 반환하고 토큰이 없으면 401")
    void getMyStores() throws Exception {
        saveStore(ownerId, 1, "내 상점");

        mockMvc.perform(get("/api/v1/users/me/stores").header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].name").value("내 상점"));
        mockMvc.perform(get("/api/v1/users/me/stores").header(HttpHeaders.AUTHORIZATION, otherBearer))
                .andExpect(jsonPath("$.data", hasSize(0)));
        mockMvc.perform(get("/api/v1/users/me/stores"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("소유자는 상점을 수정할 수 있다")
    void update() throws Exception {
        Long storeId = saveStore(ownerId, 1, "이전 이름");

        mockMvc.perform(patch(STORES_URL + "/" + storeId)
                        .header(HttpHeaders.AUTHORIZATION, ownerBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(2, "새 이름", null, "010-9999-9999", null, "987-65-43210")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("새 이름"))
                .andExpect(jsonPath("$.data.categoryId").value(2));

        Store saved = storeMapper.findById(storeId).orElseThrow();
        assertThat(saved.getName()).isEqualTo("새 이름");
        assertThat(saved.getCategoryId()).isEqualTo(2);
        assertThat(saved.getBusinessRegistrationNumber()).isEqualTo("987-65-43210");
        assertThat(saved.getUserId()).isEqualTo(ownerId);
    }

    @Test
    @DisplayName("소유자가 아니면 수정할 때 403 STORE_ACCESS_DENIED를 반환하고 바꾸지 않는다")
    void updateNotOwner() throws Exception {
        Long storeId = saveStore(ownerId, 1, "내 상점");

        mockMvc.perform(patch(STORES_URL + "/" + storeId)
                        .header(HttpHeaders.AUTHORIZATION, otherBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody("뺏은 상점")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STORE_ACCESS_DENIED"));

        assertThat(storeMapper.findById(storeId).orElseThrow().getName()).isEqualTo("내 상점");
    }

    @Test
    @DisplayName("없는 카테고리로 수정하면 404 CATEGORY_NOT_FOUND를 반환한다")
    void updateUnknownCategory() throws Exception {
        Long storeId = saveStore(ownerId, 1, "내 상점");

        mockMvc.perform(patch(STORES_URL + "/" + storeId)
                        .header(HttpHeaders.AUTHORIZATION, ownerBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(999, "내 상점", null, "02-123-4567", null, "123-45-67890")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CATEGORY_NOT_FOUND"));
    }

    @Test
    @DisplayName("소유자가 삭제하면 200을 반환하고 이후 조회·목록에서 제외된다")
    void deleteStore() throws Exception {
        Long storeId = saveStore(ownerId, 1, "삭제할 상점");

        mockMvc.perform(delete(STORES_URL + "/" + storeId).header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        assertThat(storeMapper.findById(storeId)).isEmpty();
        mockMvc.perform(get(STORES_URL + "/" + storeId))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete(STORES_URL + "/" + storeId).header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("STORE_NOT_FOUND"));
    }

    @Test
    @DisplayName("소유자가 아니면 삭제할 때 403 STORE_ACCESS_DENIED를 반환하고 삭제하지 않는다")
    void deleteNotOwner() throws Exception {
        Long storeId = saveStore(ownerId, 1, "내 상점");

        mockMvc.perform(delete(STORES_URL + "/" + storeId).header(HttpHeaders.AUTHORIZATION, otherBearer))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STORE_ACCESS_DENIED"));

        assertThat(storeMapper.findById(storeId)).isPresent();
    }

    @Test
    @DisplayName("토큰 없이 수정·삭제하면 401 UNAUTHORIZED를 반환한다")
    void updateAndDeleteWithoutToken() throws Exception {
        Long storeId = saveStore(ownerId, 1, "내 상점");

        mockMvc.perform(patch(STORES_URL + "/" + storeId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody("새 이름")))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete(STORES_URL + "/" + storeId))
                .andExpect(status().isUnauthorized());
    }
}
