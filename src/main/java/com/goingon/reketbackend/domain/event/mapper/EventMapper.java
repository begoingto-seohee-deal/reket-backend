package com.goingon.reketbackend.domain.event.mapper;

import com.goingon.reketbackend.domain.event.dto.request.EventSearchRequest;
import com.goingon.reketbackend.domain.event.dto.request.UpdateEventRequest;
import com.goingon.reketbackend.domain.event.dto.response.EventListResponse;
import com.goingon.reketbackend.domain.event.entity.SaleEvent;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Mapper
public interface EventMapper {
    Optional<SaleEvent> findDetailById(@Param ("eventId") Long eventId);

    Optional<SaleEvent> findByIdForUpdate(@Param("eventId") Long eventId);

    int insert(SaleEvent event);

    int updateEvent(@Param("eventId") Long eventId,
                    @Param("request") UpdateEventRequest request);

    int softDelete(@Param("eventId") Long eventId);

    List<EventListResponse> findEvents(@Param("request")EventSearchRequest request,
                                       @Param("now")LocalDateTime now);

    long countEvents(@Param("request")EventSearchRequest request,
                     @Param("now")LocalDateTime now);

    boolean existsOpenByStoreId(@Param("storeId") Long storeId,
                                @Param("now") LocalDateTime now);

}
