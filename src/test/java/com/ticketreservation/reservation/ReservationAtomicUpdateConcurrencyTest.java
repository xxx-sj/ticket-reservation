package com.ticketreservation.reservation;

import com.ticketreservation.drop.DropItem;
import com.ticketreservation.drop.DropItemRepository;
import com.ticketreservation.drop.DropNotFoundException;
import com.ticketreservation.drop.InsufficientStockException;
import com.ticketreservation.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Cycle 1 — ATOMIC_CONDITIONAL_UPDATE (조건부 원자 감산) 동시성 검증.
 * <p>
 * 시나리오: 재고 50, 동시 100 스레드, 요청당 수량 1.
 * <p>
 * 기대:
 * <ul>
 *   <li>성공 = 재고 (50). 나머지 50 은 조건절 미충족으로 {@link InsufficientStockException}.</li>
 *   <li>SELECT 없이 단일 UPDATE 로 원자 감산 → 앱 레벨 락 불필요, tx 길이 최소.</li>
 *   <li>예기치 못한 예외(other) 0.</li>
 * </ul>
 */
@TestPropertySource(properties = "reservation.lock-strategy=ATOMIC_CONDITIONAL_UPDATE")
class ReservationAtomicUpdateConcurrencyTest extends IntegrationTestBase {

    @Autowired ReservationService reservationService;
    @Autowired DropItemRepository dropItemRepository;
    @Autowired ReservationRepository reservationRepository;

    DropItem item;

    private static final int TOTAL_STOCK = 50;
    private static final int THREADS = 100;
    private static final int QUANTITY_PER_REQUEST = 1;

    @BeforeEach
    void setUp() {
        // Given: 매 테스트마다 깨끗한 상태 (재고 TOTAL_STOCK)
        reservationRepository.deleteAll();
        dropItemRepository.deleteAll();
        item = dropItemRepository.save(DropItem.create("한정판 ATOMIC", TOTAL_STOCK));
    }

    @Test
    @DisplayName("ATOMIC: 동시 100 요청, 재고 50 → 오버셀 0 + success = 50 + availableStock = 0")
    void atomicConditionalUpdate_preventsOverSell() throws Exception {
        // Given: barrier 3개 (ready/start/done) 로 "동시 시작" 보장
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done  = new CountDownLatch(THREADS);

        AtomicInteger success      = new AtomicInteger();
        AtomicInteger insufficient = new AtomicInteger();
        AtomicInteger other        = new AtomicInteger();

        try (ExecutorService pool = Executors.newFixedThreadPool(THREADS)) {
            for (int i = 0; i < THREADS; i++) {
                final int idx = i;
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        reservationService.reserve(
                                item.getId(),
                                new CreateReservationRequest("user-" + idx, QUANTITY_PER_REQUEST)
                        );
                        success.incrementAndGet();
                    } catch (InsufficientStockException e) {
                        insufficient.incrementAndGet();
                    } catch (Throwable t) {
                        other.incrementAndGet();
                    } finally {
                        done.countDown();
                    }
                });
            }

            // When: 모든 스레드가 ready barrier 까지 도달 → 동시 시작
            assertThat(ready.await(5, TimeUnit.SECONDS))
                    .as("모든 스레드가 ready barrier 까지 도달해야 한다")
                    .isTrue();
            start.countDown();
            assertThat(done.await(60, TimeUnit.SECONDS))
                    .as("모든 스레드가 60 초 안에 완료되어야 한다")
                    .isTrue();
        }

        DropItem reloaded = dropItemRepository.findById(item.getId()).orElseThrow();
        int reservationCount = reservationRepository.findAllByDropItemId(item.getId()).size();

        String breakdown = "success=%d, insufficient=%d, other=%d, availableStock=%d, reservationCount=%d"
                .formatted(success.get(), insufficient.get(), other.get(),
                        reloaded.getAvailableStock(), reservationCount);

        // Then: 정합성 3축
        assertThat(success.get()).as("성공 = 재고. " + breakdown).isEqualTo(TOTAL_STOCK);
        assertThat(reloaded.getAvailableStock()).as("available_stock = 0. " + breakdown).isZero();
        assertThat(reservationCount).as("reservation row 수 = 재고. " + breakdown).isEqualTo(TOTAL_STOCK);

        // Then: 실패 분류 — 재고 부족만 허용, 기타 예외는 0
        assertThat(insufficient.get())
                .as("나머지 스레드는 조건절 미충족(정상 실패) 으로 끝나야 한다. " + breakdown)
                .isEqualTo(THREADS - TOTAL_STOCK);
        assertThat(other.get())
                .as("예기치 못한 예외 0. " + breakdown)
                .isZero();
    }

    @Test
    @DisplayName("ATOMIC: 존재하지 않는 dropItemId → DropNotFoundException")
    void atomicConditionalUpdate_dropNotFound() {
        // Given: DB에 없는 임의의 id
        Long nonexistentId = 999_999L;

        // When / Then: affected=0 → findById 분기가 404 로 전환되어야 한다
        //   (재고 부족과 드롭 미존재를 올바르게 구분하는지 검증)
        assertThatThrownBy(() -> reservationService.reserve(
                nonexistentId,
                new CreateReservationRequest("user-x", 1)
        )).isInstanceOf(DropNotFoundException.class);
    }
}