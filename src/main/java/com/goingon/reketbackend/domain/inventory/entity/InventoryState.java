package com.goingon.reketbackend.domain.inventory.entity;

public enum InventoryState {
    //판매 가능
    AVAILABLE,

    //임시 확보
    HOLD,

    //구매 확정
    CONFIRMED,

    //재배정 보류
    PENDING
}
