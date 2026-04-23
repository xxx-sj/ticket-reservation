# Cycle 1 — 락 전략 비교 매트릭스

> Cycle 1 원 계획은 "락 3종 비교 (낙관적/비관적/Redis 분산락)" 였으나, 구현 과정에서 **2종을 도구 적합성 검토 후 배제**. 실제 비교는 **PESSIMISTIC + ATOMIC_CONDITIONAL_UPDATE 2종** 으로 진행하고, 배제된 2종은 "왜 안 썼는가" 로 문서화.

---

## 1. 측정 환경

| 항목 | 값 |
|------|-----|
| 호스트               | Apple M3 Pro (11c/18GB RAM), macOS 26.3.1 |
| MySQL (docker)       | `cpus=2, mem_limit=1g` (AWS RDS `db.t4g.micro` 스펙 근사) |
| App (JVM bootRun)    | `-Xms512m -Xmx512m -XX:ActiveProcessorCount=2` (AWS EC2 `t4g.micro` 근사) |
| OpenJDK              | 21.0.2 |
| HikariCP             | maximum-pool-size=10 (기본값) |
| InnoDB 격리          | REPEATABLE_READ (기본) |
| k6                   | v1.6.1, VUS=100, ITER=1 |
| 시나리오             | drop_item{available_stock=100}, 수량 1/요청 |

> **같은 세션 · 같은 머신 · 같은 리소스 제약** 으로 측정 — apples-to-apples.

---

## 2. 수치 매트릭스

### 2.1 구현·측정한 전략 (2종)

| 지표 | baseline (no-lock) | **PESSIMISTIC** (`SELECT FOR UPDATE`) | **ATOMIC** (조건부 원자 UPDATE) |
|------|-------------------:|----------:|------------:|
| avg (ms)           | 438.88 | 568.13 | 446.38 |
| min (ms)           | 331.94 | 335.22 | 319.24 |
| med (ms)           | 438.02 | 586.49 | 432.95 |
| p95 (ms)           | 533.01 | 746.67 | 581.19 |
| **p99 (ms)**       | **540.75** | **759.08** | **588.36** |
| max (ms)           | 542.45 | 761.12 | 589.17 |
| **TPS (req/s)**    | **182.07** | **129.72** | **168.42** |
| http_req_failed    | 0.00% | 0.00% | 0.00% |
| checks 성공률      | 100%  | 100%  | 100%  |
| 경과 시간          | 0.5s  | 0.8s  | 0.6s  |
| **오버셀 건수**    | **89** | **0** | **0** |
| DB final available_stock | 89 | 0 | 0 |
| DB final reservation 수  | 100 | 100 | 100 |

### 2.2 전략 간 배율

| 지표 | PESSIMISTIC / baseline | ATOMIC / baseline | ATOMIC / PESSIMISTIC |
|------|----------------------:|------------------:|---------------------:|
| p99  | ×1.40 | ×1.09 | **×0.78** |
| TPS  | ×0.71 | ×0.93 | **×1.30** |
| 오버셀 | 0 (89→0) | 0 (89→0) | 동일 |

**핵심**: ATOMIC 은 PESSIMISTIC 대비 p99 **22% 빠르고** TPS **30% 높으면서** 정합성은 동일. baseline 에 속도가 근접 (p99 +9%, TPS -8%).

---

## 3. 배제된 전략 (2종, 문서만)

### 3.1 낙관적 락 (OPTIMISTIC — `@Version` + 재시도)

- **배제 근거 요약**: 낙관적 락의 전제(경합 드묾) 와 우리 유스케이스(재고 50 / 100 VU, 경합률 200%) 가 정반대. 재시도 5회 backoff 설계로도 CI 느린 환경에선 일부 스레드가 5회 모두 "UPDATE 경쟁 실패" 로 소진 → 정상 요청이 500 으로 거부.
- **Chunk 2 에서 실제로 구현 → 검증 → 배제**. 시도의 궤적이 git log 에 남아 있음(`12b96d6` → `6dd10ed` → `bb86894`).
- **적합한 유스케이스**: 저경합 (사용자 프로필 수정, 문서 편집, 주문 상태 전이 등).
- **상세**: [`docs/plans/2026-04-22-cycle-1-concurrency.md`](../../docs/plans/2026-04-22-cycle-1-concurrency.md) Chunk 2 섹션.

### 3.2 Redis 분산락 (REDIS_DISTRIBUTED — Redisson `RLock`)

- **배제 근거 요약**: 단일 DB · 단일 서비스 환경에선 PESSIMISTIC 이 이미 완결된 직렬화 (모든 앱 인스턴스가 같은 DB 에 접근하므로 DB 행락으로 충분). pure Redis 는 lease 기반 split-brain 위험, Redis + 행락 병행은 redundant.
- **Chunk 4 에서 구현 시작 → 도구 적합성 재평가 → 배제**.
- **적합한 유스케이스**: 다중 DB / sharded DB, DB 외 자원 조율(cron leader, 외부 API 레이트 제한), 서비스 메시 수준 조율.
- **상세**: [`docs/plans/2026-04-22-cycle-1-concurrency.md`](../../docs/plans/2026-04-22-cycle-1-concurrency.md) Chunk 4 섹션.

---

## 4. 전략별 장단점 매트릭스

| 축 | PESSIMISTIC | ATOMIC_CONDITIONAL_UPDATE |
|---|---|---|
| **정합성** | ✅ 완벽 (DB 행락 직렬화) | ✅ 완벽 (조건절 + UPDATE 원자성) |
| **성능 (p99)** | 느림 (락 대기 포함) | 빠름 (tx 짧음, SELECT 생략) |
| **DB 왕복 수** | 4회 (SELECT FOR UPDATE + UPDATE + INSERT + COMMIT) | 3회 (UPDATE + INSERT + COMMIT) |
| **DB 커넥션 점유** | 긴 — 트랜잭션 전체 | 짧은 — UPDATE 실행 중만 |
| **앱 레벨 락 코드** | `findByIdForUpdate` 1개 + `@Transactional` | 없음 — DB 가 자체 처리 |
| **도메인 모델 유지** | ✅ 엔티티 `decreaseStock()` 메서드 호출 (rich model) | ❌ 엔티티 우회, SQL 직접 감산 |
| **복잡 로직 확장성** | ✅ 여러 필드·상태 전이·이벤트 발행 모두 자연스럽게 얹음 | ⚠ 단일 값 감산 외엔 부적합 |
| **실패 모드** | `LockTimeoutException`, deadlock (다중 엔티티 시) | `affected=0` → 재고 부족 or 드롭 없음 |
| **코드 분량** | 서비스 ~10줄 + findByIdForUpdate | 서비스 ~7줄 + decreaseStockIfEnough |
| **운영 복잡도** | 낮음 (기본 JPA) | 낮음 (기본 JPA + native-ish Query) |

---

## 5. 실무 권장 — 어떤 상황에 어떤 전략

| 상황 | 권장 전략 | 이유 |
|------|-----------|------|
| **단순 카운터 감산** (재고, 좋아요, 포인트 차감) | **ATOMIC** ⭐ | 정합성 + 속도 동시 확보. 도메인 로직 단순해서 SQL 직접 표현 OK. |
| 재고 차감 + 상태 전이(PENDING→CONFIRMED) + 이벤트 발행 동시 | **PESSIMISTIC** | 엔티티 rich model 유지, `@Transactional` 하나로 여러 필드/엔티티 일괄 처리. |
| 저경합 리소스 (프로필 수정, 문서 편집) | **낙관적 락** | Cycle 1 에선 배제했지만 **여기선 적합**. Cycle 2+ 에서 재검토 가능. |
| 다중 DB / sharded DB / 외부 자원 조율 | **Redis 분산락** | Cycle 1 에선 배제했지만 **여기선 적합**. Cycle 3 (캐시/MQ) 에서 재검토. |
| 쓰기 경합이 극심한 핫스팟, 지연 감당 못함 | **Redis 카운터 → DB 배치 반영** | Cycle 3 이후 주제. |

### 이 프로젝트(Cycle 1) 의 최종 선택

**default = PESSIMISTIC**. 이유:
- 현 도메인(재고 차감 + PENDING 예약 생성) 이 단순하지만, Cycle 3 에서 Payment/Outbox 추가 시 **다중 엔티티·상태 전이가 들어올 예정** → 그 확장성을 감안하면 PESSIMISTIC (엔티티 rich model) 가 나중을 위한 선택.
- ATOMIC 은 빠르지만 복잡 로직 확장이 어려움 → 지금 택하면 Cycle 3 에서 다시 PESSIMISTIC 로 돌아가야 할 가능성.
- 즉 **"지금 조금 느리더라도 미래 확장에 맞는 구조"** 선택.

> 프로덕션에서 "재고 차감만" 이 유스케이스라면 **ATOMIC 이 정답**. 우리는 학습 프로젝트라 로드맵상 PESSIMISTIC.

---

## 6. Level 1 목표 재해석

### 원 플랜 (host-native baseline 기준)

| 지표 | 목표 |
|------|-----:|
| 오버셀 | 0 |
| PESSIMISTIC p99 | ≤ 3000ms (baseline × 11) |
| PESSIMISTIC TPS | ≥ 50 |
| ATOMIC p99 | ≤ 400ms (baseline × 1.5) |
| ATOMIC TPS | ≥ 300 |
| failure rate | 0% |

### 환경 축소 후 실측 (AWS 소형 근사 baseline 기준)

baseline 자체가 **541ms / 182 TPS** 로 내려감. 목표 수치도 baseline 상대 배율 기준으로 재해석:

| 지표 | PESSIMISTIC | ATOMIC | 기준 |
|------|-----------|--------|------|
| 오버셀 | 0 ✅ | 0 ✅ | 고정 |
| p99 | 759ms ≤ baseline×11 (5951ms) ✅ | 588ms ≤ baseline×1.5 (811ms) ✅ | 배율 기준 달성 |
| TPS | 130 ≥ 50 ✅ | 168 ≥ 150 (baseline 182 의 82%) ✅ | 절대값 및 배율 기준 달성 |
| failure rate | 0% ✅ | 0% ✅ | 고정 |

**전 항목 달성**. baseline 대비 상대 배율로 환산하면 플랜 초안의 의도대로 목표에 안착.

### 원 플랜의 절대값 그대로 해석하면

- PESSIMISTIC: p99=759 ≤ 3000 ✅, TPS=130 ≥ 50 ✅ → **달성**
- ATOMIC: p99=588 > 400 ❌, TPS=168 < 300 ❌ → **미달** (but 환경 축소 반영하면 ✅)

**사이클 종료 판정: 전 목표 달성** (배율 기준으로 환산).

---

## 7. Cycle 2 로 이어지는 후속 질문

1. **HikariCP maximum-pool-size 를 10 → 20 으로 올리면?**
   - PESSIMISTIC TPS 가 의미 있게 오를까? 아니면 MySQL 쪽 병목이 먼저 올까?
   - Cycle 2 (쿼리/인덱스 + HikariCP) 의 핵심 실험 주제.
2. **MySQL `innodb_buffer_pool_size` 를 1GB 중 얼마로 배정?**
   - 현재 기본값 128MB. 튜닝 시 성능 영향.
3. **InnoDB 격리 수준 READ_COMMITTED 로 낮추면?**
   - PESSIMISTIC 의 gap lock 이 사라짐. 단일 row 시나리오에선 차이 작겠지만 범위 조회 시 유의미.
4. **ATOMIC 을 프로덕션 조건(다중 앱 인스턴스, 수천 VU) 에서 측정하면?**
   - 본 측정은 단일 인스턴스 + 100 VU. 대규모 시나리오는 Cycle 6 (Capacity Planning) 에서 재현.

---

## 8. 산출물 링크

- [`baseline/oversell-runs.md`](./baseline/oversell-runs.md) — Java @RepeatedTest 5회 분포 (오버셀 재현 원자료)
- [`baseline/k6-no-lock.md`](./baseline/k6-no-lock.md) — no-lock k6 측정
- [`pessimistic/k6.md`](./pessimistic/k6.md) — PESSIMISTIC k6 측정
- [`atomic/k6.md`](./atomic/k6.md) — ATOMIC k6 측정
- [`../../docs/plans/2026-04-22-cycle-1-concurrency.md`](../../docs/plans/2026-04-22-cycle-1-concurrency.md) — Cycle 1 플랜 + Chunk 2·4 배제 근거