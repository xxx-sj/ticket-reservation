# 오버셀 재현 — 5회 반복 원자료

- 테스트: `ReservationConcurrencyTest#overSellIsReproducedWithoutLock`
- 시나리오: 재고=50, 동시 스레드=100, 요청당 수량=1
- 생성: `@AfterAll` (매 실행마다 덮어씀)

| run | success | failure | reservationCount | availableStock | oversell | inconsistency |
|----:|--------:|--------:|-----------------:|---------------:|:--------:|:-------------:|
| 1 | 100 | 0 | 100 | 39 | true | true |
| 2 | 100 | 0 | 100 | 39 | true | true |
| 3 | 100 | 0 | 100 | 39 | true | true |
| 4 | 100 | 0 | 100 | 39 | true | true |
| 5 | 100 | 0 | 100 | 39 | true | true |
