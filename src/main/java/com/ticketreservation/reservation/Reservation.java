package com.ticketreservation.reservation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "reservation")
public class Reservation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long dropItemId;

    @Column(nullable = false, length = 64)
    private String userId;

    @Column(nullable = false)
    private int quantity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ReservationStatus status;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    protected Reservation() {
        // JPA
    }

    private Reservation(Long dropItemId, String userId, int quantity) {
        this.dropItemId = dropItemId;
        this.userId = userId;
        this.quantity = quantity;
        this.status = ReservationStatus.PENDING;
        this.createdAt = Instant.now();
    }

    public static Reservation create(Long dropItemId, String userId, int quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity는 0보다 커야 한다: " + quantity);
        }
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("userId는 비어있을 수 없다");
        }
        return new Reservation(dropItemId, userId, quantity);
    }

    public Long getId() { return id; }
    public Long getDropItemId() { return dropItemId; }
    public String getUserId() { return userId; }
    public int getQuantity() { return quantity; }
    public ReservationStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
}