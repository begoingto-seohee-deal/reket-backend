package com.goingon.reketbackend.domain.event.mapper;

import com.goingon.reketbackend.TestcontainersConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest // 실제 Spring 애플리케이션 컨텍스트 실행
@Import(TestcontainersConfiguration.class) // 테스트용 DB 설정 적용
@Transactional // 각 테스트 종료 후 데이터 변경사항 롤백
class EventMapperTest {

    // 실제 MyBatis Mapper 객체 주입
    @Autowired
    private EventMapper eventMapper;

    @Test
    @DisplayName("존재하지 않는 판매 이벤트 조회 시 빈 Optional을 반환한다")
    void findDetailById_notFound() {

        // Given : 존재하지 않는 이벤트 ID
        Long eventId = -1L;

        // When : 실제 MySQL에 SELECT 실행
        var result = eventMapper.findDetailById(eventId);

        // Then : 조회 결과가 비어 있는지 검증
        assertTrue(result.isEmpty());
    }
}
