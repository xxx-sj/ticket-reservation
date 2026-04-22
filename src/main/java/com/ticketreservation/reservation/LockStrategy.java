package com.ticketreservation.reservation;

/**
 * 재고 예약 시 적용할 동시성 전략.
 *
 * <p>Cycle 1 에서 JPA 낙관적 / 비관적 / Redis 분산락 3종을 구현·비교.
 * Chunk 5 에서 비교 대상으로 {@code ATOMIC_CONDITIONAL_UPDATE} (네이티브 원자 감산) 를 추가 예정.
 *
 * <p>설정 키: {@code reservation.lock-strategy}. default 는 {@link #OPTIMISTIC}.
 */
public enum LockStrategy {
    /**
     * JPA {@code @Version} 기반 낙관적 락 + 애플리케이션 레벨 재시도.
     */
    OPTIMISTIC,

    /**
     * {@code SELECT ... FOR UPDATE} 로 행 단위 배타 락.
     */
    PESSIMISTIC,

    /**
     * Redisson {@code RLock} 기반 분산락.
     */
    REDIS_DISTRIBUTED
}