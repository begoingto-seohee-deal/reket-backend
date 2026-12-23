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
        return eventMapper.existsOpenByStoreId(storeId, LocalDateTime.now(clock));
    }
}
