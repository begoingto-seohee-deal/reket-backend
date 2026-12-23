package com.goingon.reketbackend.domain.notification.event;

import com.goingon.reketbackend.domain.notification.config.NotificationExecutorConfig;
import com.goingon.reketbackend.domain.notification.push.NotificationPusher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 알림 저장 트랜잭션이 커밋되면 접속 중인 사용자에게 보낸다 (5.6.6).
 * 커밋 후라 락을 잡고 있지 않다(transaction-policy: 락 보유 중 외부 호출 금지).
 * <p>
 * 전송은 알림 전용 실행기에서 한다(#90). 커밋한 스레드(배정 전용 스레드, 요청·스케줄러)는 전송을 기다리지 않고 바로 다음 일을 한다.
 * 전송에 실패하거나 큐가 넘쳐도 알림은 DB에 남아 목록 조회·재연결(Last-Event-ID)로 볼 수 있으므로 예외를 밖으로 던지지 않는다.
 */
@Slf4j
@Component
public class NotificationPushListener {

    private final NotificationPusher notificationPusher;
    private final TaskExecutor pushExecutor;

    public NotificationPushListener(NotificationPusher notificationPusher,
                                    @Qualifier(NotificationExecutorConfig.NOTIFICATION_PUSH_EXECUTOR) TaskExecutor pushExecutor) {
        this.notificationPusher = notificationPusher;
        this.pushExecutor = pushExecutor;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onCreated(NotificationCreatedEvent event) {
        try {
            pushExecutor.execute(() -> push(event));
        } catch (TaskRejectedException e) {
            log.warn("알림 전송 큐가 가득 차 실시간 전송을 건너뜀 (DB에는 저장됨) userId={}, notificationId={}",
                    event.userId(), event.notification().notificationId());
        }
    }

    private void push(NotificationCreatedEvent event) {
        try {
            notificationPusher.push(event.userId(), event.notification());
        } catch (RuntimeException e) {
            log.warn("알림 실시간 전송 실패 userId={}, notificationId={}",
                    event.userId(), event.notification().notificationId(), e);
        }
    }
}
