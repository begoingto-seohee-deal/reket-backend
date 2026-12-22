package com.goingon.reketbackend.domain.notification.service;

import com.goingon.reketbackend.domain.notification.entity.Notification;
import com.goingon.reketbackend.domain.notification.mapper.NotificationMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class NotificationServiceImpl implements NotificationService {

    private final NotificationMapper notificationMapper;
    private final Clock clock;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void createAllocationReserved(AllocationReservedNotice notice) {
        notificationMapper.insert(Notification.allocationReserved(notice.userId(), notice.allocationId(),
                notice.productName(), notice.quantity(), notice.expiresAt(), LocalDateTime.now(clock)));
    }
}
