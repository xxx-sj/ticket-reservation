package com.ticketreservation.reservation;

import com.ticketreservation.drop.DropItem;
import com.ticketreservation.drop.DropItemRepository;
import com.ticketreservation.support.IntegrationTestBase;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 오버셀 재현 테스트 — Cycle 1 baseline 분포 수집용.
 * <p>
 * <b>PASS = 오버셀/상태 불일치 관측.</b>
 * 락이 없어 여러 트랜잭션이 같은 availableStock 기준선을 동시에 읽고 각자 차감하기 때문.
 * <p>
 * Cycle 1 플랜의 "5회 반복 분포"를 1회 gradle 실행으로 수집하기 위해 {@link RepeatedTest}로 구조화.
 * 매 반복 수치는 static 컬렉션에 쌓이고 {@link AfterAll}에서
 * {@code experiments/cycle-1/baseline/oversell-runs.md} 로 markdown 표를 덮어쓴다.
 * <p>
 * 이 테스트 자체는 Chunk 2({@code @Version} 도입)에서 삭제 예정 —
 * 생성된 markdown은 {@code experiments/} 에 영구 보존되어 Before 수치 근거로 남는다.
 */
class ReservationConcurrencyTest extends IntegrationTestBase {

    @Autowired ReservationService reservationService;
    @Autowired DropItemRepository dropItemRepository;
    @Autowired ReservationRepository reservationRepository;

    DropItem item;

    private static final int TOTAL_STOCK = 50;
    private static final int THREADS = 100;
    private static final int QUANTITY_PER_REQUEST = 1;

    private static final Path OUT_PATH =
            Paths.get("experiments/cycle-1/baseline/oversell-runs.md");

    private static final List<Observation> OBSERVATIONS = new ArrayList<>();

    private record Observation(
            int run,
            int success,
            int failure,
            int reservationCount,
            int availableStock,
            int totalStock
    ) {
        boolean overSell() {
            return success > totalStock || availableStock < 0;
        }

        boolean inconsistency() {
            return reservationCount > totalStock
                    || availableStock != (totalStock - reservationCount);
        }
    }

    @BeforeEach
    void setUp() {
        // Given: 매 반복마다 깨끗한 상태 (재고 TOTAL_STOCK 짜리 상품 1개)
        reservationRepository.deleteAll();
        dropItemRepository.deleteAll();
        item = dropItemRepository.save(DropItem.create("한정판", TOTAL_STOCK));
    }

    @RepeatedTest(5)
    @DisplayName("MVP(락 없음): 동시 100 요청에서 오버셀 또는 상태 불일치 발생 (5회 반복)")
    void overSellIsReproducedWithoutLock(RepetitionInfo repetitionInfo) throws Exception {
        // Given: 재고 50개, 동시 100명이 각 1개씩 예약 시도
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(THREADS);

        AtomicInteger success = new AtomicInteger();
        AtomicInteger failure = new AtomicInteger();

        try (ExecutorService executor = Executors.newFixedThreadPool(THREADS)) {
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
            assertThat(ready.await(5, TimeUnit.SECONDS))
                    .as("모든 스레드가 ready barrier 까지 도달해야 한다")
                    .isTrue();
            start.countDown();
            assertThat(done.await(30, TimeUnit.SECONDS))
                    .as("모든 스레드가 30초 안에 완료되어야 한다")
                    .isTrue();
        }
        // try-with-resources 의 close() 가 자동으로 shutdown + awaitTermination 수행.
        // done latch 대기 후이므로 즉시 반환된다.

        // Then: "있을 수 없는 상태" 중 하나가 관측되어야 한다
        DropItem reloaded = dropItemRepository.findById(item.getId()).orElseThrow();
        int reservationCount = reservationRepository.findAllByDropItemId(item.getId()).size();

        Observation o = new Observation(
                repetitionInfo.getCurrentRepetition(),
                success.get(), failure.get(), reservationCount,
                reloaded.getAvailableStock(), TOTAL_STOCK
        );
        OBSERVATIONS.add(o);

        assertThat(o.overSell() || o.inconsistency())
                .as("락이 없으므로 오버셀 또는 상태 불일치가 관측되어야 한다. "
                        + "run=%d, success=%d, failure=%d, reservationCount=%d, availableStock=%d (totalStock=%d)",
                        o.run(), o.success(), o.failure(), o.reservationCount(),
                        o.availableStock(), o.totalStock())
                .isTrue();
    }

    /**
     * 모든 반복 종료 후 markdown 표로 덤프.
     * <p>
     * 덮어쓰기 — 매 실행이 최신 측정값을 만든다.
     * CI에서도 파일이 쓰이지만 커밋은 로컬에서 명시적으로만 이뤄지므로 drift 없음.
     */
    @AfterAll
    static void dumpMarkdown() {
        StringBuilder sb = new StringBuilder();
        sb.append("# 오버셀 재현 — 5회 반복 원자료\n\n");
        sb.append("- 테스트: `ReservationConcurrencyTest#overSellIsReproducedWithoutLock`\n");
        sb.append("- 시나리오: 재고=").append(TOTAL_STOCK)
          .append(", 동시 스레드=").append(THREADS)
          .append(", 요청당 수량=").append(QUANTITY_PER_REQUEST).append("\n");
        sb.append("- 생성: `@AfterAll` (매 실행마다 덮어씀)\n\n");
        sb.append("| run | success | failure | reservationCount | availableStock | oversell | inconsistency |\n");
        sb.append("|----:|--------:|--------:|-----------------:|---------------:|:--------:|:-------------:|\n");
        for (Observation o : OBSERVATIONS) {
            sb.append(String.format(
                    "| %d | %d | %d | %d | %d | %s | %s |%n",
                    o.run(), o.success(), o.failure(), o.reservationCount(),
                    o.availableStock(), o.overSell(), o.inconsistency()));
        }
        try {
            Files.createDirectories(OUT_PATH.getParent());
            Files.writeString(OUT_PATH, sb.toString());
        } catch (IOException e) {
            // 측정 파일 쓰기 실패는 테스트 결과 신호가 아니므로 WARN 로그만 남기고 예외를 소비.
            // (CI 환경 권한/디스크 이슈로 테스트가 FAIL로 오염되지 않도록 방어.)
            System.err.println("[cycle-1 baseline] oversell-runs.md 저장 실패: " + e.getMessage());
        }
    }
}