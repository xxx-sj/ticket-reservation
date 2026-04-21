package com.ticketreservation.reservation;

import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

@RestController
@RequestMapping("/api/drops/{dropId}/reservations")
public class ReservationController {

    private final ReservationService reservationService;

    public ReservationController(ReservationService reservationService) {
        this.reservationService = reservationService;
    }

    @PostMapping
    public ResponseEntity<ReservationResponse> create(
            @PathVariable Long dropId,
            @Valid @RequestBody CreateReservationRequest request
    ) {
        Reservation saved = reservationService.reserve(dropId, request);
        ReservationResponse body = ReservationResponse.from(saved);
        return ResponseEntity
                .created(URI.create("/api/reservations/" + saved.getId()))
                .body(body);
    }
}