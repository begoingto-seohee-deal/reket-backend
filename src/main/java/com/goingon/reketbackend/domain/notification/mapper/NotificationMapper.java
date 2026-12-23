package com.goingon.reketbackend.domain.notification.mapper;

import com.goingon.reketbackend.domain.notification.entity.Notification;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface NotificationMapper {

    int insert(Notification notification);
}
