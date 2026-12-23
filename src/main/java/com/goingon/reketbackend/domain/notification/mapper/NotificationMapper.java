package com.goingon.reketbackend.domain.notification.mapper;

import com.goingon.reketbackend.domain.notification.entity.Notification;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Mapper
public interface NotificationMapper {

    int insert(Notification notification);

    /**
     * 읽음 처리용. 알림 행만 잠가 같은 알림의 동시 읽음 요청을 줄 세운다.
     */
    Optional<Notification> findByIdForUpdate(@Param("notificationId") Long notificationId);

    /**
     * 최신순 (idx_notifications_user_created).
     */
    List<Notification> findAllByUserId(@Param("userId") Long userId,
                                       @Param("offset") long offset,
                                       @Param("size") int size);

    long countByUserId(@Param("userId") Long userId);

    /**
     * 안 읽은 알림만 읽음으로 바꾼다. 이미 읽었으면 0건이고 처음 읽은 시각은 그대로다.
     */
    int markRead(@Param("notificationId") Long notificationId, @Param("readAt") LocalDateTime readAt);

    /**
     * 사용자의 안 읽은 알림을 모두 읽음으로 바꾼다 (idx_notifications_user_read). 이미 읽은 알림의 시각은 그대로다.
     */
    int markAllRead(@Param("userId") Long userId, @Param("readAt") LocalDateTime readAt);

    /**
     * 안 읽은 알림 수 (idx_notifications_user_read). 헤더 배지용.
     */
    long countUnreadByUserId(@Param("userId") Long userId);
}
