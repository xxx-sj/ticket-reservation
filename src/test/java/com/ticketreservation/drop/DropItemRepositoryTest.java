package com.ticketreservation.drop;

import com.ticketreservation.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DropItemRepositoryTest extends IntegrationTestBase {

    @Autowired
    DropItemRepository dropItemRepository;

    @Test
    @DisplayName("DropItem을 저장하고 조회할 수 있다")
    void saveAndLoad() {
        // Given: 총 재고 100개짜리 상품
        DropItem saved = dropItemRepository.save(DropItem.create("에어포스 1 한정판", 100));

        // When: id로 조회
        DropItem found = dropItemRepository.findById(saved.getId()).orElseThrow();

        // Then: 저장된 값이 그대로 복원된다
        assertThat(found.getName()).isEqualTo("에어포스 1 한정판");
        assertThat(found.getTotalStock()).isEqualTo(100);
        assertThat(found.getAvailableStock()).isEqualTo(100);
    }

    @Test
    @DisplayName("재고가 충분하면 차감할 수 있다")
    void decreaseStock() {
        // Given: 재고 10개
        DropItem item = dropItemRepository.save(DropItem.create("상품", 10));

        // When: 3개 차감
        item.decreaseStock(3);
        dropItemRepository.save(item);

        // Then: 가용 재고가 7이 된다
        DropItem reloaded = dropItemRepository.findById(item.getId()).orElseThrow();
        assertThat(reloaded.getAvailableStock()).isEqualTo(7);
    }

    @Test
    @DisplayName("재고보다 많이 차감하면 InsufficientStockException")
    void decreaseStock_exceedsAvailable() {
        // Given: 재고 5개
        DropItem item = DropItem.create("상품", 5);

        // When/Then: 6개 차감 시도 → 재고 부족 예외
        assertThatThrownBy(() -> item.decreaseStock(6))
                .isInstanceOf(InsufficientStockException.class)
                .hasMessageContaining("available=5")
                .hasMessageContaining("requested=6");

        // Then: 상태 불변 (차감 실패 시 availableStock 원래 값 유지)
        assertThat(item.getAvailableStock()).isEqualTo(5);
    }

    @Test
    @DisplayName("차감 수량이 0 이하이면 IllegalArgumentException")
    void decreaseStock_nonPositiveQuantity() {
        // Given: 재고 10개
        DropItem item = DropItem.create("상품", 10);

        // When/Then: 0 또는 음수 차감 시도 → 잘못된 인자
        assertThatThrownBy(() -> item.decreaseStock(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> item.decreaseStock(-1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("totalStock이 0 이하이면 생성 실패")
    void create_nonPositiveTotalStock() {
        // When/Then: totalStock 0 또는 음수 → 팩토리에서 거부
        assertThatThrownBy(() -> DropItem.create("상품", 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DropItem.create("상품", -1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}