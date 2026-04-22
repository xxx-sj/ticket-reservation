# k6 baseline — no lock (Cycle 1 Before)

- **실행일**: 2026-04-22
- **시나리오**: `scripts/k6/reserve.js`, `executor=per-vu-iterations`, VUS=100, ITER=1
- **대상**: `drop_item{id=1, total_stock=100, available_stock=100}`
- **앱**: 로컬 `./gradlew bootRun`, 기본 설정 (HikariCP pool max=10, InnoDB REPEATABLE_READ)
- **락**: 미적용 (Cycle 1 Before)

## k6 출력

| 지표 | 값 |
|------|----:|
| avg                  | 169.84 ms |
| min                  | 60.49 ms |
| med                  | 174.74 ms |
| p(95)                | 259.42 ms |
| **p(99)**            | **264.86 ms** |
| max                  | 265.66 ms |
| **TPS**              | **369.07 req/s** |
| http_req_failed      | 0.00% (0/100) |
| checks (201 or 409)  | 100.00% (100/100) |
| iterations (완료)    | 100/100 |
| 경과 시간            | 0.3s |

요약 JSON: [`k6-summary.json`](./k6-summary.json)

## DB 최종 상태 (오버셀 직접 증거)

| 지표 | 값 |
|------|---:|
| `drop_item.available_stock` | **89** |
| `reservation` row 수        | **100** |
| 모두 `PENDING` 상태?        | 예 |

## 해석

- 100명이 동시에 재고 100짜리 드롭에 1개씩 예약 요청.
- 모두 **201 응답** → 예약 성공으로 간주됨 (`reservation` 100건 생성).
- 하지만 `available_stock`은 **100 → 89** 로 **11** 만 감소.
- 즉 **89건이 오버셀**: 재고 차감은 11번만 "이겼고", 나머지 89번의 decrement는 동일 스냅샷에서 읽어 동일 값으로 UPDATE하느라 lost update로 소실.
- 요약: "성공 응답 100" vs "재고 차감 11" 의 **극심한 불일치**.

### 왜 11번만 이겼나 (가설)

- HikariCP 기본 `maximum-pool-size=10`. 앱이 동시에 열 수 있는 DB 연결은 10개.
- k6가 100 VU로 요청을 쏟아도 Tomcat → HikariCP에서 10개씩 배치 처리.
- 각 배치 10개 트랜잭션은 거의 동시에 `SELECT ... FROM drop_item` 으로 같은 스냅샷(같은 `available_stock`)을 읽고, 각자 1 차감한 값을 UPDATE.
- InnoDB REPEATABLE_READ + @Version 없음 → 10개 UPDATE가 모두 성공하지만 결과적으로 **마지막 writer의 값만 남음** = `-1`만 반영됨.
- 10 배치 × "배치당 1 effective decrement" ≒ 10~11 decrements.

Java 통합 테스트([`oversell-runs.md`](./oversell-runs.md))에서도 동일한 11 패턴이 재현됨 — 재고 50, 100 요청에서도 `availableStock=39` (= 50 - 11).

## Cycle 1 의미

- **오버셀 89건 · p99 265ms**이 Cycle 1 시작점.
- 3종 락(OPTIMISTIC / PESSIMISTIC / REDIS_DISTRIBUTED) 적용 후 같은 스크립트로 재측정.
- **정합성 축**: 오버셀 0, `available_stock = 100 - reservation_count` 가 되어야 함.
- **성능 축**: p99가 이 수치 대비 얼마나 악화/유지되는지가 락 선택의 중심 논거.

## 정량 Level 1 목표 초안 (baseline 기반, 사용자 합의 필요)

| 지표 | baseline | 목표 (초안) |
|------|---------:|------------:|
| 오버셀                | 89 | **0** (전 전략 필수) |
| p(99)                | 265 ms | OPTIMISTIC ≤ 530 ms · PESSIMISTIC ≤ 800 ms · REDIS ≤ 530 ms |
| TPS                  | 369 | 각 전략 ≥ 200 (burst 0.3s 안에 완료 유지) |
| http_req_failed      | 0% | ≤ 5% (OPTIMISTIC 재시도 소진 허용치) |

> 위 목표 수치는 **사용자와 합의 후 확정**. 합의 전에는 Chunk 2 진입 금지 (CLAUDE.md §2).