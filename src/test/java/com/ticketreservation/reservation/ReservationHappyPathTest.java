package com.ticketreservation.reservation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketreservation.drop.DropItem;
import com.ticketreservation.drop.DropItemRepository;
import com.ticketreservation.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
class ReservationHappyPathTest extends IntegrationTestBase {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired DropItemRepository dropItemRepository;
    @Autowired ReservationRepository reservationRepository;

    DropItem item;

    @BeforeEach
    void setUp() {
        // Given: 매 테스트마다 깨끗한 상태
        reservationRepository.deleteAll();
        dropItemRepository.deleteAll();
        item = dropItemRepository.save(DropItem.create("한정판 스니커즈", 10));
    }

    @Test
    @DisplayName("정상 예약: 재고가 충분하면 201 + PENDING 예약 생성 + 재고 차감")
    void createReservation_success() throws Exception {
        // Given: 재고 10개 상품, 유저가 3개 예약 요청
        Map<String, Object> body = Map.of(
                "userId", "user-1",
                "quantity", 3
        );

        // When: POST /api/drops/{id}/reservations
        mockMvc.perform(post("/api/drops/{dropId}/reservations", item.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                // Then: 201 Created, PENDING 상태 응답
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reservationId").exists())
                .andExpect(jsonPath("$.dropItemId").value(item.getId()))
                .andExpect(jsonPath("$.userId").value("user-1"))
                .andExpect(jsonPath("$.quantity").value(3))
                .andExpect(jsonPath("$.status").value("PENDING"));

        // Then: DB에 Reservation 1건 생성
        assertThat(reservationRepository.findAllByDropItemId(item.getId())).hasSize(1);

        // Then: DropItem 가용 재고가 7로 감소
        DropItem reloaded = dropItemRepository.findById(item.getId()).orElseThrow();
        assertThat(reloaded.getAvailableStock()).isEqualTo(7);
    }
}