# k6 baseline — no lock (Cycle 1 Before)

- **실행일**: 2026-04-23 (재측정, 리소스 제한 적용 후)
- **시나리오**: `scripts/k6/reserve.js`, `executor=per-vu-iterations`, VUS=100, ITER=1
- **대상**: `drop_item{id=1, total_stock=100, available_stock=100}`
- **앱**: 로컬 `./gradlew bootRun` (HikariCP pool max=10 기본, InnoDB REPEATABLE_READ)
- **락**: 미적용 (`ReservationService.reserve` 가 `findById` 사용하는 상태로 임시 revert 후 측정, 측정 후 `findByIdForUpdate` 로 원복)

### 측정 환경 (AWS 소형 인스턴스 근사치)

| 항목 | 값 | 근거 |
|------|-----|------|
| 호스트               | Apple M3 Pro (11c/18GB RAM), macOS 26.3.1 | 개발 머신 |
| MySQL (docker)       | `cpus=2, mem_limit=1g` | AWS RDS `db.t4g.micro` 스펙에 맞춤 |
| App (JVM bootRun)    | `-Xms512m -Xmx512m -XX:ActiveProcessorCount=2` | AWS EC2 `t4g.micro` (2 vCPU / 1GB) 근사 — 1GB 중 heap 512MB, 나머지는 OS/JVM 오버헤드 |
| OpenJDK              | 21.0.2 | Temurin/Adoptium 64-bit Server VM |
| Docker Engine        | 25.0.3 | — |
| k6                   | v1.6.1 | 제한 없음 (부하 발생기는 앱·DB 보다 여유 있어야) |
| 네트워크             | localhost | 앱 ↔ MySQL 로컬 통신 |

> **"힌트" 의 한계**: `-XX:ActiveProcessorCount=2` 는 JVM 내부 스레드/GC 풀 크기에 대한 힌트. OS 스케줄러가 실제로 몇 코어에 띄울지는 못 막음. 엄밀한 CPU 제한은 앱도 docker 화해야 가능(향후 사이클 검토).

## k6 출력

| 지표 | 값 |
|------|----:|
| avg                  | 438.88 ms |
| min                  | 331.94 ms |
| med                  | 438.02 ms |
| p(95)                | 533.01 ms |
| **p(99)**            | **540.75 ms** |
| max                  | 542.45 ms |
| **TPS**              | **182.07 req/s** |
| http_req_failed      | 0.00% (0/100) |
| checks (201 or 409)  | 100.00% (100/100) |
| iterations (완료)    | 100/100 |
| 경과 시간            | 0.5s |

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
- 즉 **89건이 오버셀**: 재고 차감은 11번만 "이겼고", 나머지 89번의 decrement 는 동일 스냅샷에서 읽어 동일 값으로 UPDATE 하느라 lost update 로 소실.
- 요약: "성공 응답 100" vs "재고 차감 11" 의 **극심한 불일치**.

### 왜 11번만 이겼나

- HikariCP 기본 `maximum-pool-size=10`. 앱이 동시에 열 수 있는 DB 연결은 10개.
- k6 가 100 VU 로 요청을 쏟아도 Tomcat → HikariCP 에서 10개씩 배치 처리.
- 각 배치 10개 트랜잭션이 거의 동시에 `SELECT ... FROM drop_item` 으로 같은 스냅샷을 읽고, 각자 1 차감한 값을 UPDATE.
- InnoDB REPEATABLE_READ + 버전 컬럼 없음 → 10개 UPDATE 가 모두 성공하지만 결과적으로 **마지막 writer 의 값만 남음** = `-1` 만 반영.
- 10 배치 × "배치당 1 effective decrement" ≒ 10~11 decrements.

Java 통합 테스트 ([`oversell-runs.md`](./oversell-runs.md)) 에서도 동일한 11 패턴이 재현됨 — 재고 50, 100 요청에서도 `availableStock=39` (= 50 - 11).

### 리소스 제한 적용 전(host-native) 대비

| 지표 | 제한 없음 (M3 11c/18GB 전부 사용) | AWS 소형 근사 (MySQL 2c/1g, JVM 512MB) | 배수 |
|------|---:|---:|---:|
| p99  | 264.86 ms | 540.75 ms | ×2.04 |
| TPS  | 369.07 | 182.07 | ×0.49 |
| 오버셀 | 89 | 89 | 불변 (정합성 관점은 리소스와 무관) |

리소스 제한으로 **수치가 약 2배 엄격해짐** → 이후 락 전략 비교에서 차이가 더 선명하게 드러날 것.

## Cycle 1 의미

- **오버셀 89 건 · p99 540ms** 가 재정의된 Cycle 1 시작점.
- 비관적 락(`SELECT FOR UPDATE`) / Redis 분산락 / Atomic UPDATE 적용 후 동일 환경에서 재측정.
- **정합성 축**: 오버셀 0, `available_stock = 100 - reservation_count`.
- **성능 축**: p99 가 이 수치 대비 얼마나 악화 되는지가 락 선택의 중심 논거.
- 낙관적 락은 Chunk 2 에서 배제됨 (hot row 전제 불일치).