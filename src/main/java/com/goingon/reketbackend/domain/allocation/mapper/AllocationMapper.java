package com.goingon.reketbackend.domain.allocation.mapper;

import com.goingon.reketbackend.domain.allocation.entity.StockAllocation;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface AllocationMapper {

    int insert(StockAllocation allocation);

    /**
     * 해당 상품에 미확정(RESERVED) 배정이 있는 사용자. 이 사용자들은 추가 배정하지 않는다. (POL-ALC-009)
     */
    List<Long> findUserIdsWithReserved(@Param("productId") Long productId);
}
