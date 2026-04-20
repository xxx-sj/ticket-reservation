package com.ticketreservation;

import com.ticketreservation.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TicketReservationApplicationTests extends IntegrationTestBase {

    @Test
    @DisplayName("스프링 컨텍스트가 정상 기동한다")
    void contextLoads() {
        // Given: 통합 테스트 베이스 (Testcontainers MySQL + Spring 컨텍스트)
        // When: @SpringBootTest 가 컨텍스트를 로드
        // Then: 예외 없이 성공하면 기동 확인
    }
}