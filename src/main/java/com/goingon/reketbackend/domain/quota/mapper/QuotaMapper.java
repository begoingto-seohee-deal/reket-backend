package com.goingon.reketbackend.domain.quota.mapper;

import com.goingon.reketbackend.domain.quota.dto.response.ProductQuotaResponse;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

@Mapper
public interface  QuotaMapper {

    Optional<Integer> findRemainingQuantity(
        @Param("productId") Long productId,
        @Param("userId") Long userId
    );

    // 이벤트의 삭제되지 않은 상품별 사용자 한도 현황
    List<ProductQuotaResponse> findQuotasByEventId(
        @Param("eventId") Long eventId,
        @Param("userId") Long userId
    );

    // 잠금 읽기로 최신 잔여 수량 조회 (한도 행만 배타 잠금)
    Optional<Integer> findRemainingQuantityForUpdate(
        @Param("productId") Long productId,
        @Param("userId") Long userId
    );

    // 구매 한도 검증 및 임시 확보 수량 증가
    int addHeld(
        @Param("productId") Long productId,
        @Param("userId") Long userId,
        @Param("quantity") int quantity
    );

    // 임시 확보 → 구매 확정
    int moveHeldToConfirmed(
        @Param("productId") Long productId,
        @Param("userId") Long userId,
        @Param("quantity") int quantity
    );

    // 구매 확정 수량 차감
    int releaseConfirmed(
        @Param("productId") Long productId,
        @Param("userId") Long userId,
        @Param("quantity") int quantity
    );

    // 삭제되지 않은 상품 존재 여부 확인
    Optional<Long> findActiveProductId(
        @Param("productId") Long productId
    );

    // 사용자별 구매 한도 데이터가 없으면 생성
    void insertIfAbsent(
        @Param("productId") Long productId,
        @Param("userId") Long userId
    );

    // 구매 한도 검증 및 대기 수량 증가
    int addWaiting(
        @Param("productId") Long productId,
        @Param("userId") Long userId,
        @Param("quantity") int quantity
    );

    // 대기 수량 차감
    int releaseWaiting(
        @Param("productId") Long productId,
        @Param("userId") Long userId,
        @Param("quantity") int quantity
    );

    int moveWaitingToHeld(
        @Param("productId") Long productId,
        @Param("userId") Long userId,
        @Param("quantity") int quantity
    );

    // 임시 확보 수량 차감
    int releaseHeld(
        @Param("productId") Long productId,
        @Param("userId") Long userId,
        @Param("quantity") int quantity
    );
}
