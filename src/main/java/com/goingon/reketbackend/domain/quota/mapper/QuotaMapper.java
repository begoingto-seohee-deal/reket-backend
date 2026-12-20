package com.goingon.reketbackend.domain.quota.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Optional;

@Mapper
public interface  QuotaMapper {

    Optional<Integer> findRemainingQuantity(
        @Param("productId") Long productId,
        @Param("userId") Long userId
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
