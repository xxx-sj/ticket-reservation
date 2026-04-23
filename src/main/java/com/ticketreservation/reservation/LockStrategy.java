package com.ticketreservation.reservation;

/**
 * 재고 예약 시 적용할 동시성 전략.
 *
 * <p>Cycle 1 최종 구현 범위 (2종):
 * <ul>
 *   <li>{@link #PESSIMISTIC} — {@code SELECT ... FOR UPDATE} (DB 행락, 단일 DB 완결 해법)</li>
 *   <li>{@link #ATOMIC_CONDITIONAL_UPDATE} — {@code UPDATE ... WHERE id=? AND available_stock >= ?}
 *       (조건부 원자 감산, SELECT 생략으로 tx 길이 최소화)</li>
 * </ul>
 *
 * <p>배제된 전략:
 * <ul>
 *   <li>OPTIMISTIC (@Version + 재시도) — hot row 전제 불일치 (Chunk 2 결정)</li>
 *   <li>REDIS_DISTRIBUTED (Redisson RLock) — 단일 DB · 단일 서비스에 redundant / split-brain 위험 (Chunk 4 결정)</li>
 * </ul>
 *
 * <p>설정 키: {@code reservation.lock-strategy}. default 는 {@link #PESSIMISTIC}.
 */
public enum LockStrategy {
    PESSIMISTIC,
    ATOMIC_CONDITIONAL_UPDATE
}