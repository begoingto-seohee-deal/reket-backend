package com.goingon.reketbackend.domain.ai.mapper;

import com.goingon.reketbackend.domain.ai.dto.ProductSales;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/** 판매 분석 전용 조회. 다른 도메인의 테이블도 읽지만 바꾸지는 않는다. */
@Mapper
public interface AiSalesMapper {

    List<ProductSales> findProductSales(
            @Param("eventId") Long eventId,
            @Param("now") LocalDateTime now
    );
}
