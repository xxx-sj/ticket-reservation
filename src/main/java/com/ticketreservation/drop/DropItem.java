package com.ticketreservation.drop;

import com.ticketreservation.common.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "drop_item")
public class DropItem extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(nullable = false)
    private int totalStock;

    @Column(nullable = false)
    private int availableStock;

    protected DropItem() {}

    private DropItem(String name, int totalStock) {
        this.name = name;
        this.totalStock = totalStock;
        this.availableStock = totalStock;
        // createdAt/updatedAt 은 JPA Auditing 이 자동 채움
    }

    public static DropItem create(String name, int totalStock) {
        if (totalStock <= 0) {
            throw new IllegalArgumentException("totalStock은 0보다 커야 한다: " + totalStock);
        }
        return new DropItem(name, totalStock);
    }

    /**
     * 재고를 차감한다. 부족하면 {@link InsufficientStockException}.
     * <p>
     * 동시성 보호는 상위 계층({@code ReservationService} + PESSIMISTIC 락) 이 담당.
     * {@link DropItemRepository#findByIdForUpdate} 로 로드된 엔티티에서만 호출해야
     * 경합 조건 하에서도 정합성이 보장된다.
     * <p>
     * 낙관적 락(@Version) 은 hot row 전제 불일치로 배제함
     * (근거: {@code docs/plans/2026-04-22-cycle-1-concurrency.md} Chunk 2).
     */
    public void decreaseStock(int quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity는 0보다 커야 한다: " + quantity);
        }
        if (this.availableStock < quantity) {
            throw new InsufficientStockException(
                    "재고 부족: available=" + availableStock + ", requested=" + quantity);
        }
        this.availableStock -= quantity;
        // updatedAt 은 @LastModifiedDate + @PreUpdate 로 자동 갱신
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public int getTotalStock() { return totalStock; }
    public int getAvailableStock() { return availableStock; }
}