package com.goingon.reketbackend.domain.event.service;

import com.goingon.reketbackend.domain.event.mapper.EventMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class OpenEventCheckerImpl implements OpenEventChecker {

    private final EventMapper eventMapper;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public boolean hasOpenEvents(Long storeId) {
        // allocation_end_at + 여유 > now  ⇔  allocation_end_at > now - 여유
        return eventMapper.existsOpenByStoreId(storeId, LocalDateTime.now(clock).minus(ALLOCATION_GRACE));
    }
}
