package com.ticketreservation.reservation;

import com.ticketreservation.drop.DropItem;
import com.ticketreservation.drop.DropItemRepository;
import com.ticketreservation.drop.DropNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 예약 유즈케이스 — 재고 차감 + {@link Reservation} 생성을 단일 트랜잭션으로 수행.
 *
 * <p><b>현재는 락 없음</b>. Cycle 1 Chunk 3 (비관적 락) 에서 도입 예정.
 * 낙관적 락(@Version + 재시도) 은 구현 후 검토하여 배제함 — hot row + high contention
 * 전제 불일치. 배제 근거는 {@code docs/plans/2026-04-22-cycle-1-concurrency.md}
 * Chunk 2 섹션 참조.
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
        DropItem item = dropItemRepository.findById(dropItemId)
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