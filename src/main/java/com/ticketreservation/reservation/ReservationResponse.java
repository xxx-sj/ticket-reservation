package com.ticketreservation.reservation;

public record ReservationResponse(
        Long reservationId,
        Long dropItemId,
        String userId,
        int quantity,
        ReservationStatus status
) {
    public static ReservationResponse from(Reservation r) {
        return new ReservationResponse(
                r.getId(),
                r.getDropItemId(),
                r.getUserId(),
                r.getQuantity(),
                r.getStatus()
        );
    }
}