package com.goingon.reketbackend.domain.waitlist.dto.response;

/**
 * 대기 신청 결과. 같은 멱등 키의 재요청이면 created = false이고 처음 만든 신청을 그대로 돌려준다.
 */
public record WaitlistApplyResult(
        WaitlistResponse waitlist,
        boolean created
) {
}
