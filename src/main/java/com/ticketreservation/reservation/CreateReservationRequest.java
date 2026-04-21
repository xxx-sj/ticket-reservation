package com.ticketreservation.reservation;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record CreateReservationRequest(
        @NotBlank String userId,
        @Min(1) int quantity
) {
}