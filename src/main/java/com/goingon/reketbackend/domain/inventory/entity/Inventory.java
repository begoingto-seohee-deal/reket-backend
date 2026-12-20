package com.goingon.reketbackend.domain.inventory.entity;

import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Getter
@NoArgsConstructor
public class Inventory {
    private Long productId;
    private int totalStock;
    private int availableStock;
    private int holdStock;
    private int confirmedStock;
    private int pendingStock;
    private long nextWaitlistSequence;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
