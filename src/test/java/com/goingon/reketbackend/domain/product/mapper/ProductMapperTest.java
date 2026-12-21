package com.goingon.reketbackend.domain.product.mapper;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.product.dto.request.CreateProductRequest;
import com.goingon.reketbackend.domain.product.dto.response.ProductDetailResponse;
import com.goingon.reketbackend.domain.product.dto.response.ProductListResponse;
import com.goingon.reketbackend.domain.product.entity.Product;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class ProductMapperTest {

    private final ProductMapper mapper;
    private final JdbcTemplate jdbc;
    private long storeId;
    private long eventId;

    @Autowired
    ProductMapperTest(ProductMapper mapper, JdbcTemplate jdbc) {
        this.mapper = mapper;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void prepareEvent() {
        String token = UUID.randomUUID().toString();
        long userId = insertRow("""
            INSERT INTO users (email, password, name, phone_number)
            VALUES (?, 'unused', '판매자', '01000000000')
            """, token + "@example.test");
        long categoryId = insertRow("INSERT INTO categories (name) VALUES (?)", token);
        storeId = insertRow("""
            INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
            VALUES (?, ?, '상점', '01000000000', '0000000000')
            """, userId, categoryId);
        eventId = createEvent();
    }

    private long insertRow(String sql, Object... args) {
        jdbc.update(sql, args);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long createEvent() {
        return insertRow("""
            INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
            VALUES (?, '판매 이벤트', '2026-12-01', '2026-12-02', '2026-12-03', '2026-12-04')
            """, storeId);
    }

    private long createProduct(long event, String name, int available) {
        Product product = Product.builder()
            .eventId(event).name(name).price(1000L).purchaseLimit(3).build();
        mapper.insert(product);
        // 총재고와 판매 가능 수량을 구분할 수 있도록 임시 확보 수량을 포함한다.
        jdbc.update("""
            INSERT INTO inventories (product_id, total_stock, available_stock, hold_stock)
            VALUES (?, ?, ?, 2)
            """, product.getProductId(), available + 2, available);
        return product.getProductId();
    }

    @Test
    @DisplayName("상품 등록 시 생성된 키를 엔티티에 반영하고 상품 정보만 저장한다")
    void insertReturnsGeneratedKey() {
        // Given
        var request = new CreateProductRequest("무료 입장권", "입장 안내", "/ticket.png", 0L, 1, 10);
        Product product = request.toEntity(eventId);

        // When
        int inserted = mapper.insert(product);

        // Then
        assertThat(inserted).isOne();
        assertThat(product.getProductId()).isPositive();
        assertThat(jdbc.queryForObject("""
            SELECT COUNT(*) FROM products
            WHERE product_id = ? AND event_id = ? AND name = ? AND description = ? AND image_url = ?
              AND price = 0 AND purchase_limit = 1 AND is_deleted = FALSE
            """, Integer.class, product.getProductId(), eventId, "무료 입장권", "입장 안내", "/ticket.png")).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM inventories WHERE product_id = ?",
            Integer.class, product.getProductId())).isZero();
    }

    @Test
    @DisplayName("상세 조회는 설명과 이미지 및 실제 판매 가능 재고를 반환한다")
    void findDetailById() {
        // Given
        Product product = new CreateProductRequest("공연", "저녁 공연", "/show.png", 3000L, 2, 10)
            .toEntity(eventId);
        mapper.insert(product);
        long id = product.getProductId();
        jdbc.update("""
            INSERT INTO inventories (product_id, total_stock, available_stock, pending_stock)
            VALUES (?, 10, 7, 3)
            """, id);

        // When
        var detail = mapper.findDetailById(id);

        // Then
        assertThat(detail).contains(new ProductDetailResponse(
            id, eventId, "공연", "저녁 공연", "/show.png", 3000L, 2, 7));
    }

    @Test
    @DisplayName("삭제 상품과 미존재 상품은 상세와 목록에 노출되지 않는다")
    void excludeDeletedProduct() {
        long id = createProduct(eventId, "삭제 상품", 4);
        jdbc.update("UPDATE products SET is_deleted = TRUE WHERE product_id = ?", id);

        assertThat(mapper.findDetailById(id)).isEmpty();
        assertThat(mapper.findDetailById(-id)).isEmpty();
        assertThat(mapper.findByEventId(eventId)).isEmpty();
    }

    @Test
    @DisplayName("이벤트별 상품 목록을 품절 상품까지 포함해 SELECT 한 번으로 조회한다")
    void listProductsWithStockInOneQuery() {
        // Given
        long soldOut = createProduct(eventId, "품절", 0);
        createProduct(createEvent(), "다른 이벤트", 5);
        long available = createProduct(eventId, "판매 중", 7);
        long before = selectCount();

        // When
        var products = mapper.findByEventId(eventId);

        // Then
        assertThat(selectCount() - before).isOne();
        assertThat(products).containsExactly(
            new ProductListResponse(soldOut, eventId, "품절", null, 1000L, 3, 0),
            new ProductListResponse(available, eventId, "판매 중", null, 1000L, 3, 7));
        assertThat(mapper.findDetailById(soldOut)).contains(
            new ProductDetailResponse(soldOut, eventId, "품절", null, null, 1000L, 3, 0));
    }

    // 같은 트랜잭션의 MySQL 세션에서 다른 테스트의 SELECT를 제외하고 측정한다.
    private long selectCount() {
        return jdbc.queryForObject("SHOW SESSION STATUS LIKE 'Com_select'", (rs, row) -> rs.getLong(2));
    }
}
