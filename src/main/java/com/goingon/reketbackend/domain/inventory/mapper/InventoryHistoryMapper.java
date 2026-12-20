package com.goingon.reketbackend.domain.inventory.mapper;

import com.goingon.reketbackend.domain.inventory.entity.InventoryHistory;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface InventoryHistoryMapper {

    // 재고 이동 이력 저장
    int insert(InventoryHistory history);
}
