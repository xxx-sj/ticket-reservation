package com.ticketreservation.reservation;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;

/**
 * 예약 유즈케이스 — {@link LockStrategy} 에 따라 동시성 제어 경로를 분기한다.
 *
 * <p>트랜잭션은 이 서비스가 아니라 {@link TransactionalReservationExecutor} 가 연다.
 * 서비스 자체는 tx 밖에 있어, OPTIMISTIC 재시도 루프가 자연스럽게 작동한다
 * (각 시도가 독립된 tx — 이전 시도의 rollback-only 상태와 격리).
 */
@Service
public class ReservationService {

    /** OPTIMISTIC 재시도 횟수 상한 (첫 시도 포함). */
    private static final int MAX_RETRIES = 5;

    /**
     * 시도별 대기 시간(ms). 인덱스 0 은 첫 시도 전(대기 없음).
     * 고정 backoff — 경합이 심해도 총 대기 상한(185ms) 을 예측 가능하게.
     */
    private static final long[] BACKOFF_MS = {0L, 10L, 25L, 50L, 100L};

    private final TransactionalReservationExecutor executor;
    private final LockStrategy lockStrategy;

    public ReservationService(
            TransactionalReservationExecutor executor,
            @Value("${reservation.lock-strategy:OPTIMISTIC}") LockStrategy lockStrategy
    ) {
        this.executor = executor;
        this.lockStrategy = lockStrategy;
    }

    public Reservation reserve(Long dropItemId, CreateReservationRequest request) {
        return switch (lockStrategy) {
            case OPTIMISTIC         -> reserveOptimistic(dropItemId, request);
            case PESSIMISTIC        -> reservePessimistic(dropItemId, request);
            case REDIS_DISTRIBUTED  -> reserveRedis(dropItemId, request);
        };
    }

    /**
     * OPTIMISTIC — 최대 {@value #MAX_RETRIES} 회 시도, 매 시도는 독립된 트랜잭션.
     * <p>
     * {@link ObjectOptimisticLockingFailureException} 만 재시도 대상.
     * {@link com.ticketreservation.drop.InsufficientStockException} 은
     * {@code BusinessException} 계열이라 catch 에 걸리지 않고 즉시 전파 → 409 응답.
     * 재시도 모두 소진 시 마지막 예외를 그대로 re-throw → 500 응답.
     */
    private Reservation reserveOptimistic(Long dropItemId, CreateReservationRequest request) {
        ObjectOptimisticLockingFailureException last = null;
        for (int attempt = 0; attempt < MAX_RETRIES; attempt++) {
            if (attempt > 0) {
                sleepQuiet(BACKOFF_MS[attempt]);
            }
            try {
                return executor.reserveWithOptimisticLock(dropItemId, request);
            } catch (ObjectOptimisticLockingFailureException e) {
                last = e;
            }
        }
        throw last;
    }

    private Reservation reservePessimistic(Long dropItemId, CreateReservationRequest request) {
        throw new UnsupportedOperationException("PESSIMISTIC 구현은 Chunk 3 에서.");
    }

    private Reservation reserveRedis(Long dropItemId, CreateReservationRequest request) {
        throw new UnsupportedOperationException("REDIS_DISTRIBUTED 구현은 Chunk 4 에서.");
    }

    private static void sleepQuiet(long ms) {
        if (ms <= 0) return;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        }
    }
}