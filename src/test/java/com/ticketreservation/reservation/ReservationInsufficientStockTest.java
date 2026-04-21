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
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 예약 실패 플로우 응답 검증.
 * GlobalExceptionHandler 를 통해 BusinessException + @Valid 실패가
 * ErrorCode 기반 공통 포맷 {status, code, message, errors?} 으로 내려오는지 검증.
 */
@AutoConfigureMockMvc
class ReservationInsufficientStockTest extends IntegrationTestBase {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired DropItemRepository dropItemRepository;
    @Autowired ReservationRepository reservationRepository;

    DropItem item;

    @BeforeEach
    void setUp() {
        reservationRepository.deleteAll();
        dropItemRepository.deleteAll();
        item = dropItemRepository.save(DropItem.create("한정판", 2));
    }

    @Test
    @DisplayName("재고 부족: 409 + code=D001 + 재고/예약 상태 불변")
    void insufficientStock_returns409() throws Exception {
        // Given: 재고 2개 상품에 5개 요청
        Map<String, Object> body = Map.of("userId", "user-1", "quantity", 5);

        // When: POST
        mockMvc.perform(post("/api/drops/{dropId}/reservations", item.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                // Then: 409 + 공통 에러 포맷 (errors 생략)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("D001"))
                .andExpect(jsonPath("$.message").exists())
                .andExpect(jsonPath("$.errors").doesNotExist());

        // Then: 상태 불변
        DropItem reloaded = dropItemRepository.findById(item.getId()).orElseThrow();
        assertThat(reloaded.getAvailableStock()).isEqualTo(2);
        assertThat(reservationRepository.findAllByDropItemId(item.getId())).isEmpty();
    }

    @Test
    @DisplayName("존재하지 않는 dropId: 404 + code=D002")
    void dropItemNotFound_returns404() throws Exception {
        // Given: 존재하지 않는 dropId
        long nonExistentId = 999_999L;
        Map<String, Object> body = Map.of("userId", "user-1", "quantity", 1);

        // When: POST
        mockMvc.perform(post("/api/drops/{dropId}/reservations", nonExistentId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                // Then: 404 + 공통 에러 포맷 (errors 생략)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("D002"))
                .andExpect(jsonPath("$.message").exists())
                .andExpect(jsonPath("$.errors").doesNotExist());

        // Then: 예약 생성 없음
        assertThat(reservationRepository.count()).isZero();
    }

    @Test
    @DisplayName("유효성 실패 (빈 userId + quantity=0): 400 + code=C001 + errors[2]")
    void invalidRequest_returns400WithFieldErrors() throws Exception {
        // Given: 2개 필드 모두 위반 (빈 userId, quantity 0)
        Map<String, Object> body = Map.of("userId", "", "quantity", 0);

        // When: POST
        mockMvc.perform(post("/api/drops/{dropId}/reservations", item.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                // Then: 400 + 공통 에러 포맷 + errors 배열에 2개 필드
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("C001"))
                .andExpect(jsonPath("$.message").exists())
                .andExpect(jsonPath("$.errors", hasSize(2)))
                .andExpect(jsonPath("$.errors[*].field",
                        containsInAnyOrder("userId", "quantity")));

        // Then: 상태 불변
        DropItem reloaded = dropItemRepository.findById(item.getId()).orElseThrow();
        assertThat(reloaded.getAvailableStock()).isEqualTo(2);
        assertThat(reservationRepository.findAllByDropItemId(item.getId())).isEmpty();
    }
}