package com.ticketreservation.reservation;

import com.ticketreservation.drop.DropItem;
import com.ticketreservation.drop.DropItemRepository;
import com.ticketreservation.drop.DropNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 예약 유즈케이스 — 재고 차감 + {@link Reservation} 생성을 단일 트랜잭션으로 수행.
 *
 * <p><b>현재 락 전략: PESSIMISTIC ({@code SELECT ... FOR UPDATE})</b>.
 * {@link com.ticketreservation.drop.DropItemRepository#findByIdForUpdate} 가
 * 행락을 획득하고, 트랜잭션 커밋 시 해제. 동시 요청은 락 해제까지 대기 (최대 3초, 초과 시 {@code LockTimeoutException}).
 *
 * <p>낙관적 락(@Version + 재시도) 은 구현 후 배제함 — hot row + high contention 전제 불일치.
 * 배제 근거는 {@code docs/plans/2026-04-22-cycle-1-concurrency.md} Chunk 2 참조.
 */
@Service
public class ReservationService {

    private final DropItemRepository dropItemRepository;
    private final ReservationRepository reservationRepository;

    public ReservationService(
            DropItemRepository dropItemRepository,
            ReservationRepository reservationRepository
    ) {
        this.dropItemRepository = dropItemRepository;
        this.reservationRepository = reservationRepository;
    }

    @Transactional
    public Reservation reserve(Long dropItemId, CreateReservationRequest request) {
        // PESSIMISTIC — SELECT FOR UPDATE 로 행락 획득. 동시 요청은 락 해제까지 대기 (최대 3초).
        DropItem item = dropItemRepository.findByIdForUpdate(dropItemId)
                .orElseThrow(() -> new DropNotFoundException(dropItemId));
        item.decreaseStock(request.quantity());
        Reservation reservation = Reservation.create(
                dropItemId,
                request.userId(),
                request.quantity()
        );
        return reservationRepository.save(reservation);
    }
}