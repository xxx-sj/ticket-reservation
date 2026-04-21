package com.ticketreservation.reservation;

import com.ticketreservation.drop.DropItem;
import com.ticketreservation.drop.DropItemRepository;
import com.ticketreservation.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 오버셀 재현 테스트.
 * <p>
 * <b>이 테스트는 MVP에선 의도적으로 "오버셀이 발생함"을 검증한다.</b>
 * 락이 없어 여러 트랜잭션이 같은 availableStock 기준선을 동시에 읽고 각자 차감하기 때문.
 * <p>
 * Cycle 1에서 락 3종(낙관/비관/Redis) 적용 후, 이 테스트는 "오버셀 0건" 방향으로 기대값을 바꿔 재사용한다.
 */
class ReservationConcurrencyTest extends IntegrationTestBase {

    @Autowired ReservationService reservationService;
    @Autowired DropItemRepository dropItemRepository;
    @Autowired ReservationRepository reservationRepository;

    DropItem item;

    private static final int TOTAL_STOCK = 50;
    private static final int THREADS = 100;
    private static final int QUANTITY_PER_REQUEST = 1;

    @BeforeEach
    void setUp() {
        reservationRepository.deleteAll();
        dropItemRepository.deleteAll();
        item = dropItemRepository.save(DropItem.create("한정판", TOTAL_STOCK));
    }

    @Test
    @DisplayName("MVP(락 없음): 동시 100 요청에서 오버셀 또는 상태 불일치 발생 (Cycle 1 출발점)")
    void overSellIsReproducedWithoutLock() throws Exception {
        // Given: 재고 50개, 동시 100명이 각 1개씩 예약 시도
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(THREADS);

        ExecutorService executor = Executors.newFixedThreadPool(THREADS);
        AtomicInteger success = new AtomicInteger();
        AtomicInteger failure = new AtomicInteger();

        for (int i = 0; i < THREADS; i++) {
            final int index = i;
            executor.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    reservationService.reserve(
                            item.getId(),
                            new CreateReservationRequest("user-" + index, QUANTITY_PER_REQUEST)
                    );
                    success.incrementAndGet();
                } catch (Throwable ignored) {
                    failure.incrementAndGet();
                } finally {
                    done.countDown();
                }
            });
        }

        // When: 모든 스레드가 준비되면 barrier 해제 → 동시 시작
        //
        // await 반환값을 단언해서 "barrier/executor 문제"와 "오버셀 미관측"의 실패 원인을 분리한다.
        // (타임아웃으로 일부만 준비된 채 시작되면 실질적으로 직렬 실행되고 오버셀이 안 날 수 있음)
        assertThat(ready.await(5, TimeUnit.SECONDS))
                .as("모든 스레드가 ready barrier 까지 도달해야 한다")
                .isTrue();
        start.countDown();
        assertThat(done.await(30, TimeUnit.SECONDS))
                .as("모든 스레드가 30초 안에 완료되어야 한다")
                .isTrue();
        executor.shutdownNow();

        // Then: "있을 수 없는 상태" 중 하나가 관측되어야 한다
        DropItem reloaded = dropItemRepository.findById(item.getId()).orElseThrow();
        int reservationCount = reservationRepository.findAllByDropItemId(item.getId()).size();

        boolean overSell = success.get() > TOTAL_STOCK || reloaded.getAvailableStock() < 0;
        boolean inconsistency = reservationCount > TOTAL_STOCK
                || reloaded.getAvailableStock() != (TOTAL_STOCK - reservationCount);

        assertThat(overSell || inconsistency)
                .as("락이 없으므로 오버셀 또는 상태 불일치가 관측되어야 한다. "
                        + "success=%d, failure=%d, reservationCount=%d, availableStock=%d (totalStock=%d)",
                        success.get(), failure.get(), reservationCount,
                        reloaded.getAvailableStock(), TOTAL_STOCK)
                .isTrue();
    }
}