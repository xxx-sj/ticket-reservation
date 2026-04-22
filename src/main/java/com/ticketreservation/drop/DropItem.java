package com.ticketreservation.drop;

import com.ticketreservation.common.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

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

    /**
     * JPA 낙관적 락 버전. Hibernate 가 UPDATE 시 {@code WHERE id=? AND version=?}
     * 조건을 자동으로 붙이고, 0 row 변경이면 {@code ObjectOptimisticLockingFailureException}
     * 을 throw. 동시 수정 시 lost update 를 차단.
     */
    @Version
    @Column(nullable = false)
    private long version;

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
     * 동시성 보호: 엔티티 레벨에서 {@code @Version} 낙관적 락이 항상 작동한다
     * (Hibernate 가 UPDATE 시 버전 일치 확인). 락 전략 선택·재시도는
     * {@link com.ticketreservation.reservation.LockStrategy} /
     * {@link com.ticketreservation.reservation.ReservationService} 가 담당.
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
    public long getVersion() { return version; }
}