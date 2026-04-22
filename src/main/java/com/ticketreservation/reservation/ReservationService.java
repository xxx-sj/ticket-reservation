package com.ticketreservation.reservation;

import com.ticketreservation.drop.DropItem;
import com.ticketreservation.drop.DropItemRepository;
import com.ticketreservation.drop.DropNotFoundException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 예약 유즈케이스 — {@link LockStrategy} 에 따라 동시성 제어 경로를 분기한다.
 *
 * <p>현재는 {@link LockStrategy#OPTIMISTIC} 만 구현 (1회 시도, 재시도 없음).
 * {@link com.ticketreservation.drop.DropItem} 에 {@code @Version} 이 걸려 있어
 * 동시 수정 시 Hibernate 가 {@code ObjectOptimisticLockingFailureException} 을 throw 한다.
 *
 * <p>Task 2.3 에서 재시도 루프를 추가하면, 재시도는 트랜잭션 바깥에 있어야 한다
 * (rollback-only 상태의 tx 안에서 재시도 무의미). 그 시점에 별도 빈(Executor)
 * 또는 {@code TransactionTemplate} 으로 분리 예정 — 지금은 {@code @Transactional} 을
 * {@link #reserve} 에 단순하게 걸어 둔다.
 */
@Service
public class ReservationService {

    private final DropItemRepository dropItemRepository;
    private final ReservationRepository reservationRepository;
    private final LockStrategy lockStrategy;

    public ReservationService(
            DropItemRepository dropItemRepository,
            ReservationRepository reservationRepository,
            @Value("${reservation.lock-strategy:OPTIMISTIC}") LockStrategy lockStrategy
    ) {
        this.dropItemRepository = dropItemRepository;
        this.reservationRepository = reservationRepository;
        this.lockStrategy = lockStrategy;
    }

    @Transactional
    public Reservation reserve(Long dropItemId, CreateReservationRequest request) {
        return switch (lockStrategy) {
            case OPTIMISTIC         -> reserveOptimistic(dropItemId, request);
            case PESSIMISTIC        -> reservePessimistic(dropItemId, request);
            case REDIS_DISTRIBUTED  -> reserveRedis(dropItemId, request);
        };
    }

    private Reservation reserveOptimistic(Long dropItemId, CreateReservationRequest request) {
        DropItem item = dropItemRepository.findById(dropItemId)
                .orElseThrow(() -> new DropNotFoundException(dropItemId));
        item.decreaseStock(request.quantity());
        Reservation reservation = Reservation.create(
                dropItemId, request.userId(), request.quantity()
        );
        return reservationRepository.save(reservation);
    }

    private Reservation reservePessimistic(Long dropItemId, CreateReservationRequest request) {
        throw new UnsupportedOperationException("PESSIMISTIC 구현은 Chunk 3 에서.");
    }

    private Reservation reserveRedis(Long dropItemId, CreateReservationRequest request) {
        throw new UnsupportedOperationException("REDIS_DISTRIBUTED 구현은 Chunk 4 에서.");
    }
}