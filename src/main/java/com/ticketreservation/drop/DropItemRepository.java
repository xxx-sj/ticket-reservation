package com.ticketreservation.drop;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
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

    /**
     * 조건부 원자 감산 — {@code UPDATE ... WHERE id=? AND available_stock >= qty}.
     *
     * <p>한 SQL 문장에 "재고 충분한가?" 조건 + 감산을 묶어 원자 처리.
     * InnoDB 가 UPDATE 실행 중 row lock 을 찰나만 잡으므로 애플리케이션 레벨 락 불필요.
     * SELECT 가 없어 왕복 1회 + tx 길이 최소.
     *
     * <p>반환값 = 영향받은 row 수:
     * <ul>
     *   <li>{@code 1} — 재고 충분, 감산 성공</li>
     *   <li>{@code 0} — 재고 부족 (조건절 미충족) 또는 드롭 없음 → 호출자가
     *       {@link InsufficientStockException} 등으로 변환</li>
     * </ul>
     */
    @Modifying
    @Query("UPDATE DropItem d SET d.availableStock = d.availableStock - :quantity " +
           "WHERE d.id = :id AND d.availableStock >= :quantity")
    int decreaseStockIfEnough(@Param("id") Long id, @Param("quantity") int quantity);
}