package com.goingon.reketbackend.domain.waitlist.service;

import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistApplyRequest;
import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistSearchRequest;
import com.goingon.reketbackend.domain.waitlist.dto.response.WaitlistApplyResult;
import com.goingon.reketbackend.domain.waitlist.dto.response.WaitlistResponse;
import com.goingon.reketbackend.global.response.PageResponse;

public interface WaitlistService {

    WaitlistApplyResult apply(Long userId, WaitlistApplyRequest request, String idempotencyKey);

    PageResponse<WaitlistResponse> getMyWaitlists(Long userId, WaitlistSearchRequest request);

    WaitlistResponse getWaitlist(Long userId, Long waitlistId);

    WaitlistResponse decreaseQuantity(Long userId, Long waitlistId, int newQuantity);

    void cancel(Long userId, Long waitlistId);
}
