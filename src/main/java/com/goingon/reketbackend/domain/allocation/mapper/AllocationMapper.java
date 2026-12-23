package com.goingon.reketbackend.domain.allocation.mapper;

import com.goingon.reketbackend.domain.allocation.entity.AllocationDetail;
import com.goingon.reketbackend.domain.allocation.entity.AllocationStatus;
import com.goingon.reketbackend.domain.allocation.entity.StockAllocation;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Mapper
public interface AllocationMapper {

    int insert(StockAllocation allocation);

    /**
     * 해당 상품에 미확정(RESERVED) 배정이 있는 사용자. 이 사용자들은 추가 배정하지 않는다. (POL-ALC-009)
     */
    List<Long> findUserIdsWithReserved(@Param("productId") Long productId);

    /**
     * 배정 알림 문구용 상품명. 상품·이벤트·상점 삭제 여부와 상관없이 읽는다.
     * (삭제 필터가 있는 ProductService 조회는 예외로 배정 전체를 롤백시킬 수 있다)
     */
    String findProductName(@Param("productId") Long productId);

    Optional<AllocationDetail> findDetailById(@Param("allocationId") Long allocationId);

    /**
     * 배정 행만 잠근다(FOR UPDATE OF a). 재고 잠금 이후 최신 상태 재확인용. (대기·배정 변경 예외)
     */
    Optional<AllocationDetail> findDetailByIdForUpdate(@Param("allocationId") Long allocationId);

    /**
     * 같은 사용자·상품의 다른 RESERVED 배정을 잠근다. POL-ALC-009 때문에 항상 비어 있어야 한다. (POL-ALC-016 정합성 검사)
     */
    List<Long> findOtherReservedIdsForUpdate(@Param("productId") Long productId,
                                             @Param("userId") Long userId,
                                             @Param("allocationId") Long allocationId);

    List<AllocationDetail> findAllByUserId(@Param("userId") Long userId,
                                           @Param("status") AllocationStatus status,
                                           @Param("offset") long offset,
                                           @Param("size") int size);

    long countByUserId(@Param("userId") Long userId,
                       @Param("status") AllocationStatus status);

    /**
     * RESERVED일 때만 최종 상태로 바꾼다. 영향 행 수로 확정·거절·만료 경쟁을 감지한다.
     */
    int resolve(@Param("allocationId") Long allocationId,
                @Param("status") AllocationStatus status,
                @Param("resolvedAt") LocalDateTime resolvedAt);

    /**
     * 만료 시각이 지난 RESERVED 배정. 만료 스케줄러가 afterAllocationId부터 페이지로 순회한다.
     */
    List<Long> findExpiredIds(@Param("now") LocalDateTime now,
                              @Param("afterAllocationId") long afterAllocationId,
                              @Param("limit") int limit);
}
