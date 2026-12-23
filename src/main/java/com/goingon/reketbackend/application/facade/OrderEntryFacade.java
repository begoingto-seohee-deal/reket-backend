package com.goingon.reketbackend.application.facade;

import com.goingon.reketbackend.domain.admission.service.AdmissionService;
import com.goingon.reketbackend.domain.order.dto.request.CreateOrderRequest;
import com.goingon.reketbackend.domain.order.dto.response.CreateOrderResult;
import com.goingon.reketbackend.domain.order.service.OrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 선착순 주문 생성 입구 (5.7.5). 접속 대기열 입장을 확인한 요청만 주문을 만든다.
 * <p>
 * 주문과 대기열 도메인이 서로 모르게 두고, 두 서비스를 부르는 순서만 여기서 정한다 (12/23 합의 1).
 * <ul>
 *     <li>트랜잭션을 열지 않는다. 입장 확인(Redis)이 주문 트랜잭션(DB 커넥션) 전에 끝나서,
 *         입장하지 않은 요청은 DB 커넥션을 잡지 않는다</li>
 *     <li>입장 확인이 실패하면 주문 서비스를 부르지 않는다</li>
 *     <li>비즈니스 규칙은 각 서비스에 있다. 주문 규칙·트랜잭션은 OrderService가 그대로 가진다</li>
 * </ul>
 * 같은 Idempotency-Key 재요청도 입장 확인을 먼저 한다. 입장이 만료된 뒤 받은 403만으로 첫 주문이 실패했다고 볼 수 없으니
 * 프론트는 새 주문 전에 "내 주문"에서 생성 여부를 확인하게 안내한다 (12/23 합의).
 */
@Component
@RequiredArgsConstructor
public class OrderEntryFacade {

    private final AdmissionService admissionService;
    private final OrderService orderService;

    public CreateOrderResult create(Long userId, Long eventId, CreateOrderRequest request, String idempotencyKey) {
        admissionService.validateAdmission(eventId, userId);
        return orderService.create(userId, eventId, request, idempotencyKey);
    }
}
