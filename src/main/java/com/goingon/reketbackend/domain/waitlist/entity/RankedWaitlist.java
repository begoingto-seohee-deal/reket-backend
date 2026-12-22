package com.goingon.reketbackend.domain.waitlist.entity;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 내 대기 목록 조회 결과: 대기 + 현재 순번. 순번은 목록 쿼리에서 한 번에 계산한다.
 *
 * currentRank: ACTIVE이고 미배정 수량이 남았으면 (같은 상품에서 앞선 진행 중 대기 수 + 1), 그 외 null.
 * 상세 조회(countAhead + 1)와 같은 규칙이다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RankedWaitlist extends Waitlist {

    private Long currentRank;
}
