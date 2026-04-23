package com.ticketreservation.drop;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface DropItemRepository extends JpaRepository<DropItem, Long> {

    /**
     * {@code SELECT ... FOR UPDATE} — 행 단위 배타 락을 건 조회.
     *
     * <p>InnoDB REPEATABLE_READ (기본 격리) 에서 record + gap/next-key lock 조합.
     * 트랜잭션 커밋 시 락 해제.
     *
     * <p><b>lock.timeout = 3000ms</b> — 다른 트랜잭션이 쥔 락이 풀리길 최대 3초만
     * 기다리고, 초과 시 {@code LockTimeoutException} 으로 fail-fast.
     * 길게 잡으면 HikariCP pool 고갈 + HTTP 타임아웃 + 큐 폭발 위험.
     * 3초는 실무 heuristic 기반 초안 — Cycle 1 k6 측정 후 필요 시 조정.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints({@QueryHint(name = "jakarta.persistence.lock.timeout", value = "3000")})
    @Query("SELECT d FROM DropItem d WHERE d.id = :id")
    Optional<DropItem> findByIdForUpdate(@Param("id") Long id);
}