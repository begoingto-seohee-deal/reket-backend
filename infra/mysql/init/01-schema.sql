-- REKET | MySQL 8.4 | Fresh database initialization
-- Docker MYSQL_DATABASE selects the database. No DROP statements.
-- All timestamps use DATETIME(6); application and DB sessions must agree on timezone.

CREATE TABLE users (
                       user_id BIGINT NOT NULL AUTO_INCREMENT,
                       email VARCHAR(255) NOT NULL,
                       password VARCHAR(255) NOT NULL COMMENT 'Password hash',
                       name VARCHAR(50) NOT NULL,
                       phone_number VARCHAR(20) NOT NULL,
                       is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
                       created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                       updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
                       PRIMARY KEY (user_id),
                       CONSTRAINT uk_users_email UNIQUE (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE categories (
                            category_id INT NOT NULL AUTO_INCREMENT,
                            name VARCHAR(50) NOT NULL,
                            PRIMARY KEY (category_id),
                            CONSTRAINT uk_categories_name UNIQUE (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE stores (
                        store_id BIGINT NOT NULL AUTO_INCREMENT,
                        user_id BIGINT NOT NULL,
                        category_id INT NOT NULL,
                        name VARCHAR(100) NOT NULL,
                        description TEXT NULL,
                        image_url VARCHAR(500) NULL,
                        phone_number VARCHAR(20) NOT NULL,
                        email VARCHAR(255) NULL,
                        business_registration_number VARCHAR(20) NOT NULL,
                        is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
                        created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                        updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
                        PRIMARY KEY (store_id),
                        CONSTRAINT fk_stores_user FOREIGN KEY (user_id) REFERENCES users (user_id),
                        CONSTRAINT fk_stores_category FOREIGN KEY (category_id) REFERENCES categories (category_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE sale_events (
                             event_id BIGINT NOT NULL AUTO_INCREMENT,
                             store_id BIGINT NOT NULL,
                             title VARCHAR(150) NOT NULL,
                             description TEXT NULL,
                             image_url VARCHAR(500) NULL,
                             start_at DATETIME(6) NOT NULL,
                             end_at DATETIME(6) NOT NULL,
                             cancel_deadline_at DATETIME(6) NOT NULL,
                             allocation_end_at DATETIME(6) NOT NULL,
                             is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
                             created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                             updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
                             PRIMARY KEY (event_id),
                             CONSTRAINT fk_events_store FOREIGN KEY (store_id) REFERENCES stores (store_id),
                             CONSTRAINT ck_events_period CHECK (start_at < end_at),
                             INDEX idx_events_period (is_deleted, start_at, end_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE products (
                          product_id BIGINT NOT NULL AUTO_INCREMENT,
                          event_id BIGINT NOT NULL,
                          name VARCHAR(100) NOT NULL,
                          description TEXT NULL,
                          image_url VARCHAR(500) NULL,
                          price BIGINT NOT NULL,
                          purchase_limit INT NOT NULL,
                          is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
                          created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                          updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
                          PRIMARY KEY (product_id),
                          CONSTRAINT fk_products_event FOREIGN KEY (event_id) REFERENCES sale_events (event_id),
                          CONSTRAINT ck_products_price CHECK (price >= 0),
                          CONSTRAINT ck_products_limit CHECK (purchase_limit > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE inventories (
                             product_id BIGINT NOT NULL,
                             total_stock INT NOT NULL,
                             available_stock INT NOT NULL,
                             hold_stock INT NOT NULL DEFAULT 0,
                             confirmed_stock INT NOT NULL DEFAULT 0,
                             pending_stock INT NOT NULL DEFAULT 0,
                             next_waitlist_sequence BIGINT NOT NULL DEFAULT 1 COMMENT '다음 대기 접수 순번',
                             created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                             updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
                             PRIMARY KEY (product_id),
                             CONSTRAINT fk_inventories_product FOREIGN KEY (product_id) REFERENCES products (product_id),
                             CONSTRAINT ck_inventories_nonnegative CHECK (total_stock >= 0 AND available_stock >= 0 AND hold_stock >= 0 AND confirmed_stock >= 0 AND pending_stock >= 0),
                             CONSTRAINT ck_inventories_sum CHECK (total_stock = available_stock + hold_stock + confirmed_stock + pending_stock),
                             CONSTRAINT ck_inventories_sequence CHECK (next_waitlist_sequence >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE user_product_quotas (
                                     user_id BIGINT NOT NULL,
                                     product_id BIGINT NOT NULL,
                                     confirmed_quantity INT NOT NULL DEFAULT 0,
                                     held_quantity INT NOT NULL DEFAULT 0,
                                     waiting_quantity INT NOT NULL DEFAULT 0,
                                     created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                                     updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
                                     PRIMARY KEY (user_id, product_id),
                                     CONSTRAINT fk_quotas_user FOREIGN KEY (user_id) REFERENCES users (user_id),
                                     CONSTRAINT fk_quotas_product FOREIGN KEY (product_id) REFERENCES products (product_id),
                                     CONSTRAINT ck_quotas_nonnegative CHECK (confirmed_quantity >= 0 AND held_quantity >= 0 AND waiting_quantity >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE orders (
                        order_id BIGINT NOT NULL AUTO_INCREMENT,
                        user_id BIGINT NOT NULL,
                        event_id BIGINT NOT NULL,
                        order_type VARCHAR(20) NOT NULL COMMENT 'FIRST_COME, WAITLIST',
                        status VARCHAR(20) NOT NULL DEFAULT 'RESERVED',
                        total_price BIGINT NOT NULL,
                        reserved_at DATETIME(6) NOT NULL,
                        expires_at DATETIME(6) NOT NULL,
                        confirmed_at DATETIME(6) NULL,
                        cancelled_at DATETIME(6) NULL,
                        idempotency_key VARCHAR(100) COLLATE utf8mb4_0900_bin NOT NULL,
                        created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                        updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
                        PRIMARY KEY (order_id),
                        CONSTRAINT fk_orders_user FOREIGN KEY (user_id) REFERENCES users (user_id),
                        CONSTRAINT fk_orders_event FOREIGN KEY (event_id) REFERENCES sale_events (event_id),
                        CONSTRAINT uk_orders_idempotency UNIQUE (user_id, idempotency_key),
                        CONSTRAINT ck_orders_type CHECK (order_type IN ('FIRST_COME', 'WAITLIST')),
                        CONSTRAINT ck_orders_price CHECK (total_price >= 0),
                        INDEX idx_orders_expiration (status, expires_at),
                        INDEX idx_orders_user_created (user_id, created_at, order_id),
                        INDEX idx_orders_event_created (event_id, created_at, order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE waitlists (
                           waitlist_id BIGINT NOT NULL AUTO_INCREMENT,
                           user_id BIGINT NOT NULL,
                           product_id BIGINT NOT NULL,
                           queue_sequence BIGINT NOT NULL,
                           requested_quantity INT NOT NULL COMMENT '최초 신청 수량',
                           remaining_quantity INT NOT NULL COMMENT '현재 미배정 수량',
                           status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE, COMPLETED, CANCELLED, CLOSED',
                           idempotency_key VARCHAR(100) COLLATE utf8mb4_0900_bin NOT NULL,
                           created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                           updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
                           PRIMARY KEY (waitlist_id),
                           CONSTRAINT fk_waitlists_user FOREIGN KEY (user_id) REFERENCES users (user_id),
                           CONSTRAINT fk_waitlists_product FOREIGN KEY (product_id) REFERENCES products (product_id),
                           CONSTRAINT uk_waitlists_sequence UNIQUE (product_id, queue_sequence),
                           CONSTRAINT uk_waitlists_idempotency UNIQUE (user_id, idempotency_key),
                           CONSTRAINT ck_waitlists_sequence CHECK (queue_sequence >= 1),
                           CONSTRAINT ck_waitlists_quantity CHECK (requested_quantity > 0 AND remaining_quantity >= 0 AND remaining_quantity <= requested_quantity),
                           CONSTRAINT ck_waitlists_status CHECK (status IN ('ACTIVE', 'COMPLETED', 'CANCELLED', 'CLOSED')),
                           INDEX idx_waitlists_queue (product_id, status, queue_sequence),
                           INDEX idx_waitlists_user_created (user_id, created_at, waitlist_id),
                           INDEX idx_waitlists_user_product (user_id, product_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE stock_allocations (
                                   allocation_id BIGINT NOT NULL AUTO_INCREMENT,
                                   waitlist_id BIGINT NOT NULL,
                                   quantity INT NOT NULL,
                                   status VARCHAR(20) NOT NULL DEFAULT 'RESERVED' COMMENT 'RESERVED, CONFIRMED, REJECTED, EXPIRED, CANCELLED',
                                   allocated_at DATETIME(6) NOT NULL,
                                   expires_at DATETIME(6) NOT NULL,
                                   resolved_at DATETIME(6) NULL,
                                   created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                                   updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
                                   PRIMARY KEY (allocation_id),
                                   CONSTRAINT fk_allocations_waitlist FOREIGN KEY (waitlist_id) REFERENCES waitlists (waitlist_id),
                                   CONSTRAINT ck_allocations_quantity CHECK (quantity > 0),
                                   CONSTRAINT ck_allocations_period CHECK (expires_at > allocated_at),
                                   CONSTRAINT ck_allocations_status CHECK (status IN ('RESERVED', 'CONFIRMED', 'REJECTED', 'EXPIRED', 'CANCELLED')),
                                   INDEX idx_allocations_expiration (status, expires_at),
                                   INDEX idx_allocations_waitlist_status (waitlist_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE order_items (
                             order_item_id BIGINT NOT NULL AUTO_INCREMENT,
                             order_id BIGINT NOT NULL,
                             product_id BIGINT NOT NULL,
                             allocation_id BIGINT NULL COMMENT '대기 배정 구매에만 연결',
                             product_name VARCHAR(100) NOT NULL,
                             quantity INT NOT NULL,
                             unit_price BIGINT NOT NULL,
                             created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                             PRIMARY KEY (order_item_id),
                             CONSTRAINT fk_order_items_order FOREIGN KEY (order_id) REFERENCES orders (order_id),
                             CONSTRAINT fk_order_items_product FOREIGN KEY (product_id) REFERENCES products (product_id),
                             CONSTRAINT fk_order_items_allocation FOREIGN KEY (allocation_id) REFERENCES stock_allocations (allocation_id),
                             CONSTRAINT uk_order_items_allocation UNIQUE (allocation_id),
                             CONSTRAINT ck_order_items_quantity CHECK (quantity > 0),
                             CONSTRAINT ck_order_items_price CHECK (unit_price >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE inventory_histories (
                                     history_id BIGINT NOT NULL AUTO_INCREMENT,
                                     order_id BIGINT NULL,
                                     product_id BIGINT NOT NULL,
                                     allocation_id BIGINT NULL,
                                     from_state VARCHAR(20) NULL,
                                     to_state VARCHAR(20) NULL,
                                     quantity INT NOT NULL,
                                     event_type VARCHAR(30) NOT NULL,
                                     movement_key VARCHAR(150) COLLATE utf8mb4_0900_bin NOT NULL COMMENT '재고 이동 단위 멱등 키',
                                     created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                                     PRIMARY KEY (history_id),
                                     CONSTRAINT fk_histories_order FOREIGN KEY (order_id) REFERENCES orders (order_id),
                                     CONSTRAINT fk_histories_product FOREIGN KEY (product_id) REFERENCES products (product_id),
                                     CONSTRAINT fk_histories_allocation FOREIGN KEY (allocation_id) REFERENCES stock_allocations (allocation_id),
                                     CONSTRAINT uk_histories_movement UNIQUE (movement_key),
                                     CONSTRAINT ck_histories_quantity CHECK (quantity > 0),
                                     INDEX idx_histories_product_created (product_id, created_at, history_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE notifications (
                               notification_id BIGINT NOT NULL AUTO_INCREMENT,
                               user_id BIGINT NOT NULL,
                               allocation_id BIGINT NULL,
                               type VARCHAR(30) NOT NULL,
                               title VARCHAR(150) NOT NULL,
                               content TEXT NOT NULL,
                               target_url VARCHAR(500) NULL,
                               read_at DATETIME(6) NULL,
                               created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                               PRIMARY KEY (notification_id),
                               CONSTRAINT fk_notifications_user FOREIGN KEY (user_id) REFERENCES users (user_id),
                               CONSTRAINT fk_notifications_allocation FOREIGN KEY (allocation_id) REFERENCES stock_allocations (allocation_id),
                               CONSTRAINT uk_notifications_allocation_type UNIQUE (allocation_id, type),
                               INDEX idx_notifications_user_created (user_id, created_at, notification_id),
                               INDEX idx_notifications_user_read (user_id, read_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Service-level invariants (not enforceable by these row-level CHECK constraints):
-- 1. confirmed_quantity + held_quantity + waiting_quantity <= products.purchase_limit
-- 2. At most one unresolved allocation per user/product across all waitlist entries.
-- 3. FIFO, deadline checks, order/product/event consistency and atomic inventory history.
-- 4. Idempotency key reuse must verify the original request payload.
-- Confirm status enums and deadline relationships before adding further CHECK constraints.
