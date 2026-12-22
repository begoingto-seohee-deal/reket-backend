package com.goingon.reketbackend.domain.waitlist.mapper;

import com.goingon.reketbackend.domain.waitlist.entity.RankedWaitlist;
import com.goingon.reketbackend.domain.waitlist.entity.Waitlist;
import com.goingon.reketbackend.domain.waitlist.entity.WaitlistStatus;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Mapper
public interface WaitlistMapper {

    int insert(Waitlist waitlist);

    Optional<Waitlist> findById(@Param("waitlistId") Long waitlistId);

    /**
     * 잠금 읽기(FOR UPDATE). 재고 잠금 이후 최신 상태 재검증용. 일반 조회와 달리 스냅샷이 아닌 커밋된 최신 값을 읽는다.
     */
    Optional<Waitlist> findByIdForUpdate(@Param("waitlistId") Long waitlistId);

    Optional<Waitlist> findByUserIdAndIdempotencyKey(@Param("userId") Long userId,
                                                     @Param("idempotencyKey") String idempotencyKey);

    /**
     * 내 대기 목록. 항목마다 현재 순번(currentRank)을 함께 계산한다. 순번 조건은 countAhead와 같다.
     */
    List<RankedWaitlist> findAllByUserId(@Param("userId") Long userId,
                                   @Param("status") WaitlistStatus status,
                                   @Param("offset") long offset,
                                   @Param("size") int size);

    long countByUserId(@Param("userId") Long userId,
                       @Param("status") WaitlistStatus status);

    /**
     * 같은 상품에서 나보다 앞선(순번이 작은) 진행 중 대기 중 미배정 수량이 남은 건수.
     */
    long countAhead(@Param("productId") Long productId,
                    @Param("queueSequence") Long queueSequence);

    /**
     * 배정 대상 대기를 순번 순서로 잠근다. ACTIVE이고 미배정 수량이 남은 대기만.
     */
    List<Waitlist> findAllocationCandidatesForUpdate(@Param("productId") Long productId);

    /**
     * 같은 사용자·상품의 진행 중 대기를 잠근다. 재고·배정 잠금 이후 호출한다.
     */
    List<Waitlist> findActiveByUserAndProductForUpdate(@Param("productId") Long productId,
                                                       @Param("userId") Long userId);

    /**
     * 진행 중 대기를 끝낸다(CANCELLED 또는 CLOSED, 미배정 0). ACTIVE이고 미배정 수량이 expected일 때만.
     */
    int terminate(@Param("waitlistId") Long waitlistId,
                  @Param("status") WaitlistStatus status,
                  @Param("expectedRemaining") int expectedRemaining);

    List<Long> findClosableProductIds(@Param("now") LocalDateTime now,
                                      @Param("afterProductId") long afterProductId,
                                      @Param("limit") int limit);

    /**
     * 미배정 수량이 0이고 RESERVED 배정이 없을 때만 COMPLETED. 조건에 안 맞으면 0건(정상).
     */
    int completeIfFulfilled(@Param("waitlistId") Long waitlistId);

    /**
     * 미배정 수량 변경. 조회 시점의 수량(expected)과 같고 ACTIVE일 때만 바꾼다. 영향 행 수로 경쟁을 감지한다.
     */
    int updateRemainingQuantity(@Param("waitlistId") Long waitlistId,
                                @Param("expectedRemaining") int expectedRemaining,
                                @Param("newRemaining") int newRemaining);

    /**
     * 취소. ACTIVE이고 미배정 수량이 expected일 때만 CANCELLED, 미배정 수량 0으로 바꾼다.
     */
    int cancel(@Param("waitlistId") Long waitlistId,
               @Param("expectedRemaining") int expectedRemaining);
}
