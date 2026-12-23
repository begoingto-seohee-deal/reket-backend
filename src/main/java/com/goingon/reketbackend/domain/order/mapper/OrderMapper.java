package com.goingon.reketbackend.domain.order.mapper;

import com.goingon.reketbackend.domain.order.dto.request.OrderSearchRequest;
import com.goingon.reketbackend.domain.order.dto.response.OrderSummaryResponse;
import com.goingon.reketbackend.domain.order.entity.Order;
import com.goingon.reketbackend.domain.order.entity.OrderItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Mapper
public interface OrderMapper {

    int insertOrder(Order order);

    int insertItem(OrderItem item);

    Optional<Order> findByUserIdAndIdempotencyKey(
        @Param("userId") Long userId,
        @Param("idempotencyKey") String idempotencyKey
    );

    Optional<Order> findById(@Param("orderId") Long orderId);

    // 상태 전이 전에 주문 행만 배타 잠금 (재고·한도 잠금 이후 호출)
    Optional<Order> findByIdForUpdate(@Param("orderId") Long orderId);

    // product_id 오름차순: 재고·한도 잠금 순서와 같다
    List<OrderItem> findItemsByOrderId(@Param("orderId") Long orderId);

    // RESERVED이고 만료 전일 때만 확정
    int confirm(@Param("orderId") Long orderId, @Param("now") LocalDateTime now);

    // 허용된 이전 상태일 때만 취소
    int cancel(
        @Param("orderId") Long orderId,
        @Param("fromStatus") String fromStatus,
        @Param("now") LocalDateTime now
    );

    // RESERVED이고 만료 시각이 지났을 때만 만료
    int expire(@Param("orderId") Long orderId, @Param("now") LocalDateTime now);

    // 만료 대상 주문 ID (order_id 오름차순, afterOrderId 다음부터)
    List<Long> findExpiredIds(
        @Param("now") LocalDateTime now,
        @Param("afterOrderId") long afterOrderId,
        @Param("limit") int limit
    );

    List<OrderSummaryResponse> findMyOrders(
        @Param("userId") Long userId,
        @Param("request") OrderSearchRequest request,
        @Param("now") LocalDateTime now
    );

    long countMyOrders(
        @Param("userId") Long userId,
        @Param("request") OrderSearchRequest request,
        @Param("now") LocalDateTime now
    );

    // 판매자용: 이벤트의 주문 (최신순). 소유자 확인은 Service에서 한다
    List<Order> findByEventId(
        @Param("eventId") Long eventId,
        @Param("request") OrderSearchRequest request,
        @Param("now") LocalDateTime now
    );

    long countByEventId(
        @Param("eventId") Long eventId,
        @Param("request") OrderSearchRequest request,
        @Param("now") LocalDateTime now
    );

    // orderIds는 비어 있으면 안 된다
    List<OrderItem> findItemsByOrderIds(@Param("orderIds") List<Long> orderIds);
}
