package com.ticketreservation.reservation;

import com.ticketreservation.drop.DropItem;
import com.ticketreservation.drop.DropItemRepository;
import com.ticketreservation.drop.DropNotFoundException;
import com.ticketreservation.drop.InsufficientStockException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 예약 유즈케이스 — {@link LockStrategy} 에 따라 재고 차감 경로를 분기한다.
 *
 * <ul>
 *   <li>{@link LockStrategy#PESSIMISTIC} — {@code SELECT FOR UPDATE} 로 행락 획득 후 차감</li>
 *   <li>{@link LockStrategy#ATOMIC_CONDITIONAL_UPDATE} — 조건부 UPDATE 한 문장으로 원자 감산</li>
 * </ul>
 *
 * <p>배제된 전략의 근거는 {@code docs/plans/2026-04-22-cycle-1-concurrency.md}
 * Chunk 2 (낙관적), Chunk 4 (Redis 분산락) 섹션 참조.
 */
@Service
public class ReservationService {

    private final DropItemRepository dropItemRepository;
    private final ReservationRepository reservationRepository;
    private final LockStrategy lockStrategy;

    public ReservationService(
            DropItemRepository dropItemRepository,
            ReservationRepository reservationRepository,
            @Value("${reservation.lock-strategy:PESSIMISTIC}") LockStrategy lockStrategy
    ) {
        this.dropItemRepository = dropItemRepository;
        this.reservationRepository = reservationRepository;
        this.lockStrategy = lockStrategy;
    }

    @Transactional
    public Reservation reserve(Long dropItemId, CreateReservationRequest request) {
        return switch (lockStrategy) {
            case PESSIMISTIC              -> reservePessimistic(dropItemId, request);
            case ATOMIC_CONDITIONAL_UPDATE -> reserveAtomic(dropItemId, request);
        };
    }

    private Reservation reservePessimistic(Long dropItemId, CreateReservationRequest request) {
        // SELECT FOR UPDATE 로 행락 획득 → 동시 요청은 락 해제까지 대기 (최대 3초)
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

    private Reservation reserveAtomic(Long dropItemId, CreateReservationRequest request) {
        // 조건부 원자 UPDATE: SELECT 없이 한 문장으로 감산 + 조건 체크.
        // affected=0 → 재고 부족 또는 드롭 없음. 둘 중 무엇인지 구분하려면 findById 필요.
        int affected = dropItemRepository.decreaseStockIfEnough(dropItemId, request.quantity());
        if (affected == 0) {
            // 먼저 드롭 존재 여부부터 확인 — 없으면 DropNotFoundException, 있으면 재고 부족.
            dropItemRepository.findById(dropItemId)
                    .orElseThrow(() -> new DropNotFoundException(dropItemId));
            throw new InsufficientStockException(
                    "재고 부족: dropItemId=" + dropItemId + ", requested=" + request.quantity());
        }
        Reservation reservation = Reservation.create(
                dropItemId,
                request.userId(),
                request.quantity()
        );
        return reservationRepository.save(reservation);
    }
}