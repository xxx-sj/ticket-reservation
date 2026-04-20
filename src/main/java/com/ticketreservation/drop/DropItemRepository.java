package com.ticketreservation.drop;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DropItemRepository extends JpaRepository<DropItem, Long> {
}