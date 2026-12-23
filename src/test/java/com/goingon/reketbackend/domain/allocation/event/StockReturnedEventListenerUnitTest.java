package com.goingon.reketbackend.domain.allocation.event;

import com.goingon.reketbackend.domain.allocation.service.AllocationService;
import com.goingon.reketbackend.domain.inventory.event.StockReturnedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * 리스너의 큐잉 규칙 (#80): 같은 상품 합치기, 시작 후 다시 받기, 큐 초과·배정 실패를 밖으로 던지지 않기.
 * 실행기는 작업을 모아 두는 가짜를 써서 언제 실행할지 테스트가 정한다.
 */
class StockReturnedEventListenerUnitTest {

    private final AllocationService allocationService = mock(AllocationService.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final List<Runnable> tasks = new ArrayList<>();
    private boolean rejectAll;

    private final TaskExecutor executor = task -> {
        if (rejectAll) {
            throw new TaskRejectedException("full");
        }
        tasks.add(task);
    };

    private StockReturnedEventListener listener;

    @BeforeEach
    void setUp() {
        given(transactionManager.getTransaction(any())).willReturn(new SimpleTransactionStatus());
        listener = new StockReturnedEventListener(allocationService, transactionManager, executor);
    }

    @Test
    @DisplayName("같은 상품의 반환이 배정 전에 여러 번 오면 배정은 한 번만 큐에 들어간다")
    void coalescesSameProduct() {
        listener.onStockReturned(new StockReturnedEvent(1L));
        listener.onStockReturned(new StockReturnedEvent(1L));
        listener.onStockReturned(new StockReturnedEvent(2L));

        assertThat(tasks).hasSize(2);
        tasks.forEach(Runnable::run);
        verify(allocationService, times(1)).allocate(1L);
        verify(allocationService, times(1)).allocate(2L);
    }

    @Test
    @DisplayName("배정이 시작된 뒤 돌아온 재고는 다시 큐에 들어간다 (실행 중 반환분을 놓치지 않음)")
    void requeuesAfterStart() {
        given(allocationService.allocate(1L)).willAnswer(invocation -> {
            listener.onStockReturned(new StockReturnedEvent(1L));   // 배정 도중 같은 상품 반환
            return null;
        });
        listener.onStockReturned(new StockReturnedEvent(1L));

        tasks.getFirst().run();

        assertThat(tasks).hasSize(2);
        assertThat(listener.isQueued(1L)).isTrue();
    }

    @Test
    @DisplayName("큐가 가득 차 거절되면 예외 없이 건너뛰고, 다음 반환은 다시 큐에 넣는다 (보완 스케줄러가 메움)")
    void rejectedIsSkipped() {
        rejectAll = true;
        assertThatCode(() -> listener.onStockReturned(new StockReturnedEvent(1L))).doesNotThrowAnyException();
        assertThat(listener.isQueued(1L)).isFalse();

        rejectAll = false;
        listener.onStockReturned(new StockReturnedEvent(1L));
        assertThat(tasks).hasSize(1);
    }

    @Test
    @DisplayName("배정이 실패해도 예외를 밖으로 던지지 않고, 표시가 지워져 다음 반환을 받는다")
    void allocationFailureIsSwallowed() {
        willThrow(new IllegalStateException("boom")).given(allocationService).allocate(1L);
        listener.onStockReturned(new StockReturnedEvent(1L));

        assertThatCode(() -> tasks.getFirst().run()).doesNotThrowAnyException();
        assertThat(listener.isQueued(1L)).isFalse();
        verify(transactionManager, never()).commit(any());
    }
}
