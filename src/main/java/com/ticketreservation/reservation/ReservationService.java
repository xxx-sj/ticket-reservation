package com.ticketreservation.reservation;

import com.ticketreservation.drop.DropItem;
import com.ticketreservation.drop.DropItemRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.NoSuchElementException;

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

    /**
     * 예약을 생성한다.
     * <p>
     * 단일 트랜잭션, <b>락 없음</b> (의도적 — Cycle 1에서 해결).
     * 동시 호출 시 재고 기준선을 공유하지 않으므로 오버셀 가능.
     */
    @Transactional
    public Reservation reserve(Long dropItemId, CreateReservationRequest request) {
        DropItem item = dropItemRepository.findById(dropItemId)
                .orElseThrow(() -> new NoSuchElementException(
                        "DropItem not found: " + dropItemId));

        item.decreaseStock(request.quantity());
        Reservation reservation = Reservation.create(
                dropItemId,
                request.userId(),
                request.quantity()
        );
        return reservationRepository.save(reservation);
    }
}