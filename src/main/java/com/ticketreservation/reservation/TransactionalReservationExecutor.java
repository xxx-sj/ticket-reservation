package com.ticketreservation.reservation;

import com.ticketreservation.drop.DropItem;
import com.ticketreservation.drop.DropItemRepository;
import com.ticketreservation.drop.DropNotFoundException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 예약의 DB 작업을 트랜잭션 경계 안에서 수행하는 실행기.
 *
 * <p>{@link ReservationService} 가 OPTIMISTIC 재시도 루프 안에서 이 빈을 호출한다.
 * 별도 빈으로 분리한 이유 — Spring AOP 프록시는 self-invocation 에 적용되지 않아,
 * 같은 클래스 안에서 {@code this.xxx()} 로 호출하면 {@code @Transactional} 이 무시된다.
 * Executor 빈을 주입받아 호출하면 프록시가 걸려 매 호출이 독립된 트랜잭션이 된다
 * (재시도 루프가 이전 시도의 rollback-only 상태와 격리됨).
 *
 * <p>Chunk 3 (PESSIMISTIC) / Chunk 4 (REDIS_DISTRIBUTED) 에서 이 빈에 메서드를
 * 추가해 전략별 실행 경로를 여기에 모은다.
 */
@Component
public class TransactionalReservationExecutor {

    private final DropItemRepository dropItemRepository;
    private final ReservationRepository reservationRepository;

    public TransactionalReservationExecutor(
            DropItemRepository dropItemRepository,
            ReservationRepository reservationRepository
    ) {
        this.dropItemRepository = dropItemRepository;
        this.reservationRepository = reservationRepository;
    }

    /**
     * OPTIMISTIC 경로 — {@code findById} (standard) → decreaseStock → save.
     * <p>
     * {@link com.ticketreservation.drop.DropItem} 의 {@code @Version} 덕에 동시 수정 시
     * 커밋 시점에 Hibernate 가 {@code ObjectOptimisticLockingFailureException} 을 throw.
     * 재시도는 호출자({@link ReservationService}) 의 책임.
     */
    @Transactional
    public Reservation reserveWithOptimisticLock(Long dropItemId, CreateReservationRequest request) {
        DropItem item = dropItemRepository.findById(dropItemId)
                .orElseThrow(() -> new DropNotFoundException(dropItemId));
        item.decreaseStock(request.quantity());
        Reservation reservation = Reservation.create(
                dropItemId, request.userId(), request.quantity()
        );
        return reservationRepository.save(reservation);
    }
}