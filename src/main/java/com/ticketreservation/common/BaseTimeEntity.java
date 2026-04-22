package com.ticketreservation.common;

import jakarta.persistence.Column;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.MappedSuperclass;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.Instant;

/**
 * 생성/수정 시각을 자동 기록하는 JPA Auditing 베이스.
 *
 * <p>Spring Data JPA {@link AuditingEntityListener} 가
 * {@code @PrePersist} / {@code @PreUpdate} 시점에
 * {@link CreatedDate} / {@link LastModifiedDate} 필드를 자동 채움.
 *
 * <p>활성화 필요: Application 클래스에 {@code @EnableJpaAuditing}.
 */
@MappedSuperclass
@EntityListeners(AuditingEntityListener.class)
public abstract class BaseTimeEntity {

    @CreatedDate
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @LastModifiedDate
    @Column(nullable = false)
    private Instant updatedAt;

    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}