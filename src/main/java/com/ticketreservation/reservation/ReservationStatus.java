package com.ticketreservation.reservation;

public enum ReservationStatus {
    /**
     * MVP에서 유일하게 사용되는 상태.
     * <p>
     * 상태 전이 (PENDING → CONFIRMED/CANCELED) 및 TTL 만료 처리는 Cycle 3에서 도입.
     */
    PENDING
}