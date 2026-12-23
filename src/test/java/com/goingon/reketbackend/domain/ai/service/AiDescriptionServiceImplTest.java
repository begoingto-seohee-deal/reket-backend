package com.goingon.reketbackend.domain.ai.service;

import com.goingon.reketbackend.domain.ai.client.AiTextClient;
import com.goingon.reketbackend.domain.ai.config.AiProperties;
import com.goingon.reketbackend.domain.ai.dto.request.GenerateDescriptionRequest;
import com.goingon.reketbackend.domain.ai.entity.DescriptionTone;
import com.goingon.reketbackend.domain.ai.exception.AiErrorCode;
import com.goingon.reketbackend.domain.ai.store.AiUsageStore;
import com.goingon.reketbackend.domain.store.service.StoreService;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class AiDescriptionServiceImplTest {

    @Test
    @DisplayName("API 키가 없으면 횟수를 쓰거나 AI를 부르지 않고 AI_NOT_CONFIGURED로 알린다")
    void rejectsWhenKeyIsMissing() {
        AiUsageStore aiUsageStore = mock(AiUsageStore.class);
        AiTextClient aiTextClient = mock(AiTextClient.class);
        AiProperties properties = new AiProperties("", "https://ai.test/v1", "test-model",
                Duration.ofSeconds(1), Duration.ofSeconds(1), 700, 30);
        AiDescriptionService service = new AiDescriptionServiceImpl(
                mock(StoreService.class), new AiUsageLimiter(aiUsageStore, properties, Clock.systemUTC()), aiTextClient);

        assertThatThrownBy(() -> service.generate(1L,
                new GenerateDescriptionRequest(1L, "딸기 모찌", null, DescriptionTone.FRIENDLY)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AiErrorCode.AI_NOT_CONFIGURED));
        verifyNoInteractions(aiUsageStore, aiTextClient);
    }
}
