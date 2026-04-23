# Cycle 1 — 동시성 (Concurrency) Implementation Plan

> **For agentic workers:** REQUIRED: Use superpowers:subagent-driven-development (if subagents available) or superpowers:executing-plans to implement this plan. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** MVP에서 의도적으로 남겨둔 오버셀(lost update)을 **JPA 낙관적 락 / JPA 비관적 락 / Redis 분산락** 3종으로 각각 해결하고, 동일 시나리오에서 TPS·p99·재시도율·코드 복잡도를 **Before/After 수치로 비교**한 뒤 블로그 1편으로 정리한다.

**Architecture:** 기존 단일 Gradle 모듈 유지. `reservation` 패키지에 `LockStrategy` enum을 추가하고, `ReservationService`가 설정값(`reservation.lock-strategy`)에 따라 분기한다. `@Version`은 엔티티 전역에 작용하므로 Chunk 2 시점에 `DropItem`에 도입 — 이 시점부터 기본 전략은 OPTIMISTIC (MVP의 "락 없음" 상태는 Cycle 0에서 끝). Redis 분산락은 Redisson `RLock`을 wrapping한 `RedisDistributedLock` 컴포넌트로 제공하고, 락 획득 후 `TransactionTemplate`으로 트랜잭션을 수행해 self-invocation 문제를 피한다.

**Tech Stack:** Java 21, Spring Boot 3.3, JPA(Hibernate) + MySQL 8, Redisson 3.x, Testcontainers(MySQL + Redis), JUnit 5 + AssertJ, **k6** (신규 — baseline 및 각 락별 TPS/p99 측정), Docker Compose.

**Spec:** [`docs/specs/2026-04-19-mvp-design.md`](../specs/2026-04-19-mvp-design.md) §4 (사이클 로드맵) · §11 (에러 시나리오) · CLAUDE.md §Cycle 1 진입 시작점.

**Working directory:** `/Users/overlay/Documents/workspace/projects/ticket-reservation`

**Working branch:** `cycle-1-concurrency` → `main` (PR 머지)

---

## 작업 원칙 재확인 (이 사이클에서 특히 중요)

1. **측정 전 숫자 목표 금지**: Level 1 숫자 목표는 Chunk 1의 baseline 측정 **후** 정한다. 본 플랜의 "Level 1 목표" 섹션은 Chunk 1 종료 시 채워 넣는다.
2. **Before/After 수치로만 주장**: 각 락 구현 후 동일 k6 시나리오로 재측정. 숫자 없으면 "튜닝했다" 주장 금지.
3. **TDD 우선**: 각 락 구현 전, `@TestPropertySource`로 전략을 고정한 실패 테스트부터 작성 (Red → Green → 리뷰 → 측정).
4. **test-reviewer 필수**: 테스트 파일 변경 커밋 전 `test-reviewer` 서브에이전트 호출. CRITICAL 있으면 커밋 차단.
5. **배포 영향 자동 감지**: 이 사이클은 `application.yml` 추가 키, DB 스키마(`version` 컬럼), Redis 신규 의존 등 **배포 영향 변경**을 포함한다. PR 본문 체크리스트에 자동 포함 (전역 룰).
6. **한 주제만**: 이 사이클은 **동시성**만. 캐시/MQ/모니터링은 이후 사이클.

---

## 파일 구조 (Cycle 1 완료 시 변경 / 신규 / 삭제)

### 신규
```
scripts/
├── k6/
│   └── reserve.js                                             # 동시성 k6 시나리오
└── README.md                                                  # k6 실행 가이드

experiments/
└── cycle-1/
    ├── baseline/
    │   ├── oversell-runs.md                                   # 오버셀 테스트 5회 반복 원자료 (@AfterAll 자동 생성)
    │   └── k6-no-lock.md                                      # k6 no-lock baseline
    ├── optimistic/
    │   ├── k6.md                                              # OPTIMISTIC k6 결과
    │   └── notes.md                                           # 재시도 분포·Lock exception 관측
    ├── pessimistic/
    │   ├── k6.md
    │   ├── isolation-level.md                                 # InnoDB REPEATABLE_READ + next-key lock 관찰
    │   └── deadlock-observation.md                            # deadlock 재현 시도 결과
    ├── redis/
    │   ├── k6.md
    │   └── notes.md                                           # Redisson RLock 동작 관찰
    └── comparison.md                                          # 3종 비교 매트릭스

src/main/java/com/ticketreservation/reservation/
├── LockStrategy.java                                          # enum (OPTIMISTIC/PESSIMISTIC/REDIS_DISTRIBUTED)
├── TransactionalReservationExecutor.java                      # @Transactional reserve 내부 실행기 (self-invocation 우회)
└── RedisDistributedLock.java                                  # Redisson RLock wrapper

src/main/java/com/ticketreservation/common/
└── RedissonConfig.java                                        # RedissonClient 빈

src/test/java/com/ticketreservation/reservation/
├── ReservationOptimisticLockConcurrencyTest.java
├── ReservationPessimisticLockConcurrencyTest.java
└── ReservationRedisDistributedLockConcurrencyTest.java

docs/blog/
└── 2026-04-22-cycle-1-concurrency.md                          # 블로그 초안
```

### 수정
```
build.gradle.kts                                               # redis / redisson 의존 추가
src/main/resources/application.yml                             # reservation.lock-strategy, spring.data.redis.*
src/main/java/com/ticketreservation/drop/DropItem.java         # @Version 필드 추가
src/main/java/com/ticketreservation/drop/DropItemRepository.java  # findByIdForUpdate (PESSIMISTIC_WRITE)
src/main/java/com/ticketreservation/reservation/ReservationService.java  # 전략 분기
src/test/java/com/ticketreservation/support/IntegrationTestBase.java     # Redis Testcontainer 추가
CLAUDE.md                                                       # 현재 상태 Cycle 1 완료 반영
README.md                                                       # 사이클 목차 상태 + 수치 반영
```

### 삭제
```
src/test/java/com/ticketreservation/reservation/ReservationConcurrencyTest.java
  # Cycle 0의 "오버셀 재현" 테스트는 baseline 수치 기록 후 삭제.
  # 이유: Chunk 2에서 @Version 도입 시 더 이상 "오버셀 관측"이 불가하므로 assertion이 무의미해짐.
  # 수치는 experiments/cycle-1/baseline/oversell-java-runs.md 에 영구 보존.
```

---

## 파일별 책임

| 파일 | 책임 |
|------|------|
| `LockStrategy` | enum — 3가지 락 전략을 코드로 타입화. default는 OPTIMISTIC. |
| `ReservationService` | 전략 enum에 따라 분기. 재시도 루프(OPTIMISTIC), 트랜잭셔널 위임(PESSIMISTIC), Redis 락 래핑(REDIS_DISTRIBUTED). |
| `TransactionalReservationExecutor` | `@Transactional`로 실제 DB 작업을 수행. `ReservationService`가 `REDIS_DISTRIBUTED`에서 self-invocation 우회를 위해 이 빈을 호출. |
| `RedisDistributedLock` | Redisson `RLock`을 키 단위로 `withLock(key, Supplier)` API로 감싼 얇은 wrapper. |
| `RedissonConfig` | 단일 노드 Redis 접속 설정 빈. |
| `DropItem` | `@Version long version` 필드 추가. 나머지는 그대로. |
| `DropItemRepository` | `findByIdForUpdate(Long)` — `@Lock(PESSIMISTIC_WRITE)` + `@QueryHints(javax.persistence.lock.timeout=3000)` (선택적). |
| `IntegrationTestBase` | 기존 MySQL Testcontainer + 신규 Redis Testcontainer. `@DynamicPropertySource`로 spring properties 등록. |
| `scripts/k6/reserve.js` | 고정 드롭 id(`1`) 대상 POST 반복. VU/duration 파라미터. |
| `experiments/cycle-1/**` | 측정 결과 보존. git에 커밋해 Before/After 비교 근거. |

---

## 전제 — 실행 환경

- macOS (zsh), Docker Desktop 실행 중, `./gradlew`, `docker compose` 사용 가능.
- `k6`: `brew install k6` 로 설치 (없으면 Chunk 1에서 설치).
- GitHub CLI `gh`: PR 생성용 (Chunk 5).
- Port 사용: 8080(앱), 3306(MySQL), 6379(Redis).

---

## Level 1 목표 (2026-04-22 baseline 기반, 사용자 합의 완료)

**Baseline (Cycle 1 Before)** — 출처: [`experiments/cycle-1/baseline/k6-no-lock.md`](../../experiments/cycle-1/baseline/k6-no-lock.md) · [`oversell-runs.md`](../../experiments/cycle-1/baseline/oversell-runs.md)

| 지표 | 값 |
|------|---:|
| p99                     | 265 ms |
| TPS                     | 369 req/s |
| http_req_failed         | 0% |
| 오버셀 건수             | 89 (100 reservation vs 11 decrement) |
| DB `available_stock`    | 89 (시작 100) |

### 정성 목표 (hard, 고정)
- [ ] 모든 전략에서 **오버셀 0건** & `available_stock ≥ 0` (정합성).
- [ ] 각 전략의 TPS · p99 · 실패모드를 동일 k6 시나리오로 보고서화.
- [ ] 실패 모드 문서화 — Pessimistic 락 타임아웃/deadlock, Atomic `available_stock < qty` 조건 미충족.

### 정량 목표 (soft, baseline 기반)

| 전략 | p99 | TPS | failure 허용 | 주요 실패 모드 |
|------|----:|----:|-------------:|----------------|
| **PESSIMISTIC**                     | ≤ 3000 ms (baseline × 11) | ≥ 50  | 0%    | 행락 직렬화 감안 (100 VU × 15–30 ms ≈ 1.5–3 s 예상) |
| **ATOMIC_CONDITIONAL_UPDATE**       | ≤ 400 ms (baseline × 1.5) | ≥ 300 | 0%    | 조건절 `available_stock >= qty` 미충족 → `InsufficientStockException` (409) |

> **OPTIMISTIC 제외** — Chunk 2 결정(2026-04-23): hot row + high contention 전제 불일치로 배제. 상세 근거는 Chunk 2 섹션 참조.
>
> **REDIS_DISTRIBUTED 제외** — Chunk 4 결정(2026-04-23): 단일 DB · 단일 서비스 환경에선 PESSIMISTIC 이 이미 모든 인스턴스 간 직렬화를 보장. Pure Redis 락은 split-brain 위험, Redis + 행락은 redundant. 상세 근거는 Chunk 4 섹션 참조.
>
> **ATOMIC_CONDITIONAL_UPDATE** 는 Chunk 5 비교 단계에서 추가됨 (2026-04-22 합의). JPA rich model 을 우회하는 `@Modifying @Query` 기반 원자 업데이트. 실무 관점 포트폴리오 보강.

### 사이클 종료 판정
- 2 전략 모두 **오버셀 0 + 각 p99 목표 충족**.
- 목표 미달 전략도 "왜 미달인가" 를 블로그에서 분석 (미달 자체가 학습 소재; 예: PESSIMISTIC p99 3s 초과 시 HikariCP 병목 → Cycle 2 연결).

---

## Chunk 1: Baseline 측정 + k6 setup + Level 1 목표 정의

> **Chunk 목적**: Cycle 1의 "측정"을 확보한다. Java 오버셀 테스트를 5회 반복해 수치 분포를 잡고, k6로 TPS/p99를 측정해 baseline 스냅샷을 git에 박는다. 이 수치가 **사이클 종료 기준**이 된다.

> **실행 중 변경 (2026-04-22)**: Task 1.1/1.2를 `@RepeatedTest(5) + @AfterAll` 패턴으로 통합. stdout 로깅 + 외부 bash 5회 loop 대신 **1회 gradle 실행으로 5개 관측 + markdown 자동 생성**. 생성 파일: `experiments/cycle-1/baseline/oversell-runs.md`. 아래 Task 1.1/1.2 본문은 원 계획의 참고용이며 실제 실행은 Task 1.1 상단의 통합 방식으로 진행.
>
> **첫 측정 실측**: 재고=50, 동시=100, 5회 전부 `success=100, reservationCount=100, availableStock=39` (락 미적용, 2x 오버셀 재현).

### Task 1.1: experiments 디렉토리 + 오버셀 테스트 stdout 로깅

**Files:**
- Create: `experiments/cycle-1/baseline/` (빈 디렉토리 — `.gitkeep` 생성)
- Modify (임시): `src/test/java/com/ticketreservation/reservation/ReservationConcurrencyTest.java` (stdout 로깅 1줄 추가)

- [ ] **Step 1: 디렉토리 생성**

```bash
mkdir -p experiments/cycle-1/{baseline,optimistic,pessimistic,redis}
touch experiments/cycle-1/baseline/.gitkeep
touch experiments/cycle-1/optimistic/.gitkeep
touch experiments/cycle-1/pessimistic/.gitkeep
touch experiments/cycle-1/redis/.gitkeep
```

- [ ] **Step 2: ReservationConcurrencyTest에 stdout 로깅 1줄 추가**

assertion 바로 앞에 `System.out.println("[baseline] success=%d, failure=%d, reservationCount=%d, availableStock=%d".formatted(...));` 를 넣는다. 기존 테스트는 PASS 할 때 assertion 메시지가 안 보이므로 5회 반복 측정을 위해 표준출력으로 빼둔다.

> 이 편집은 "일회성 관측용" 임시 패턴이지만, Chunk 2에서 이 테스트 자체를 제거하므로 최종적으로 남지 않는다.

- [ ] **Step 3: 전체 테스트 통과 확인**

```bash
./gradlew test --tests "com.ticketreservation.reservation.ReservationConcurrencyTest"
```

Expected: PASS. stdout에 baseline 라인 1줄 확인.

- [ ] **Step 4: 커밋 (임시 로깅 단계, rebase-squash 대상)**

```bash
git add experiments/cycle-1 src/test/java/com/ticketreservation/reservation/ReservationConcurrencyTest.java
git commit -m "chore(experiments): cycle-1 measurement 디렉토리 + baseline stdout 로깅"
```

---

### Task 1.2: Java 오버셀 테스트 5회 반복 → 분포 기록

**Files:**
- Create: `experiments/cycle-1/baseline/oversell-java-runs.md`

- [ ] **Step 1: 오버셀 테스트 5회 반복 실행 (--rerun-tasks로 캐시 무력화)**

```bash
for i in 1 2 3 4 5; do
  echo "=== run $i ==="
  ./gradlew test --tests "com.ticketreservation.reservation.ReservationConcurrencyTest" --rerun-tasks \
    2>&1 | grep -E "\[baseline\]"
done
```

Expected: 5개의 `[baseline] success=..., failure=..., reservationCount=..., availableStock=...` 라인.

- [ ] **Step 2: `experiments/cycle-1/baseline/oversell-java-runs.md` 작성**

형식:
```markdown
# Java 오버셀 재현 테스트 — baseline 분포 (Cycle 1 시작점)

- 시나리오: TOTAL_STOCK=50, THREADS=100, QUANTITY=1
- 실행일: 2026-04-22
- 락 미적용 (`@Version` 도입 전)
- 환경: Testcontainers MySQL 8.0.39, HikariCP 기본값(10)

| Run | success | failure | reservationCount | availableStock | 오버셀? | 불일치? |
|-----|---------|---------|-------------------|----------------|---------|----------|
| 1   |         |         |                   |                |         |          |
| 2   |         |         |                   |                |         |          |
| 3   |         |         |                   |                |         |          |
| 4   |         |         |                   |                |         |          |
| 5   |         |         |                   |                |         |          |

## 관찰
- ...
- Cycle 1 목적: 위 분포를 0건(오버셀 0, availableStock ≥ 0, reservationCount = success = 50)으로 수렴시킨다.
```

실행 결과 값을 표에 채워 넣는다. 분석 포인트:
- success 평균값과 TOTAL_STOCK=50 차이 (얼마나 overshoot 되는지)
- availableStock이 음수가 되는 빈도
- failure(@Version 없이도 DB unique constraint 등으로 실패하는 경우는 거의 없음 — 대부분 success)

- [ ] **Step 3: 커밋**

```bash
git add experiments/cycle-1/baseline/oversell-java-runs.md
git commit -m "docs(experiments): cycle-1 baseline — 오버셀 5회 분포 기록"
```

---

### Task 1.3: k6 설치 확인 + reserve.js 작성

**Files:**
- Create: `scripts/k6/reserve.js`
- Create: `scripts/README.md`

- [ ] **Step 1: k6 설치 확인**

```bash
k6 version
```

없으면:
```bash
brew install k6
```

- [ ] **Step 2: `scripts/k6/reserve.js` 작성**

```javascript
import http from 'k6/http';
import { check } from 'k6';

export const options = {
  scenarios: {
    burst: {
      executor: 'per-vu-iterations',
      vus: __ENV.VUS ? parseInt(__ENV.VUS) : 100,
      iterations: __ENV.ITER ? parseInt(__ENV.ITER) : 1,
      maxDuration: '60s',
    },
  },
  thresholds: {
    // 임계값은 고정하지 않는다 (측정이 목적, 차단이 목적이 아님).
    // Chunk 5에서 비교 완료 후 필요하면 수치 추가.
    http_req_failed: ['rate<1.0'],
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(95)', 'p(99)', 'max'],
};

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const DROP_ID = __ENV.DROP_ID || '1';

export default function () {
  const payload = JSON.stringify({
    userId: `vu-${__VU}-iter-${__ITER}`,
    quantity: 1,
  });
  const res = http.post(
    `${BASE}/api/drops/${DROP_ID}/reservations`,
    payload,
    { headers: { 'Content-Type': 'application/json' } }
  );
  check(res, {
    'status is 201 or 409': (r) => r.status === 201 || r.status === 409,
  });
}
```

**설계 메모**:
- `per-vu-iterations`로 1회씩만 — Java 오버셀 테스트와 동일한 "1인당 1회" 구조를 복제해 직접 비교 가능.
- 201(예약 성공) 또는 409(재고 부족 — Cycle 1 완료 후엔 이것이 "락이 막은 정상 실패") 둘 다 healthy 응답으로 간주.
- VUS/ITER/DROP_ID/BASE_URL 모두 env로 override 가능.

- [ ] **Step 3: `scripts/README.md` 작성**

```markdown
# scripts/

## k6

### 사전 조건
- `docker compose up -d` 로 MySQL/Redis 기동 중.
- 앱 실행: `./gradlew bootRun` (별도 터미널).
- seed: `DROP_ID=1` 의 drop_item 이 `total_stock=100, available_stock=100` 으로 존재.

```bash
docker exec -it tr-mysql mysql -uapp -papp ticket_reservation -e \
  "INSERT INTO drop_item (name, total_stock, available_stock, created_at, updated_at, version) \
   VALUES ('k6-seed', 100, 100, NOW(), NOW(), 0);"
```

### 기본 실행
```bash
k6 run scripts/k6/reserve.js
```

### 파라미터 override
```bash
VUS=100 ITER=1 DROP_ID=1 BASE_URL=http://localhost:8080 \
  k6 run scripts/k6/reserve.js
```

### JSON 요약 결과 저장
```bash
k6 run scripts/k6/reserve.js --summary-export experiments/cycle-1/<strategy>/k6-summary.json
```
```

- [ ] **Step 4: 커밋**

```bash
git add scripts/k6/reserve.js scripts/README.md
git commit -m "chore(scripts): k6 reserve 시나리오 + 실행 가이드"
```

---

### Task 1.4: k6 baseline 측정 (no-lock, @Version 전 상태)

**Files:**
- Create: `experiments/cycle-1/baseline/k6-no-lock.md`
- Create: `experiments/cycle-1/baseline/k6-summary.json` (자동 생성물)

- [ ] **Step 1: 앱 기동 준비**

```bash
docker compose up -d
./gradlew bootRun &   # 또는 별도 터미널에서 포그라운드 실행
```

앱이 `Started TicketReservationApplication` 로그를 찍을 때까지 대기.

- [ ] **Step 2: DB 초기화 + seed**

```bash
docker exec -it tr-mysql mysql -uapp -papp ticket_reservation -e \
  "TRUNCATE TABLE reservation; \
   DELETE FROM drop_item; \
   INSERT INTO drop_item (name, total_stock, available_stock, created_at, updated_at) \
   VALUES ('k6-baseline', 100, 100, NOW(), NOW());"
```

> 이 시점에는 `version` 컬럼이 아직 없다 (@Version은 Chunk 2에서 도입). ddl-auto=update 가 자동 반영하므로 스키마 이슈 없음.

생성된 drop_item의 id를 확인:
```bash
docker exec -it tr-mysql mysql -uapp -papp ticket_reservation -e \
  "SELECT id, name, available_stock FROM drop_item;"
```

`DROP_ID` 값을 맞춰 k6 실행 시 env로 넘긴다.

- [ ] **Step 3: k6 실행**

```bash
VUS=100 ITER=1 DROP_ID=<확인한_id> \
  k6 run scripts/k6/reserve.js \
    --summary-export experiments/cycle-1/baseline/k6-summary.json
```

콘솔 출력에서 다음 수치를 메모:
- `http_req_duration`: avg/med/p(95)/p(99)/max
- `http_reqs`: rate (= TPS)
- `http_req_failed`: rate
- `checks`: 성공률

- [ ] **Step 4: DB 최종 상태 확인**

```bash
docker exec -it tr-mysql mysql -uapp -papp ticket_reservation -e \
  "SELECT available_stock FROM drop_item; SELECT COUNT(*) FROM reservation;"
```

available_stock과 reservation count를 기록 — **오버셀/불일치 관측 여부**의 직접 증거.

- [ ] **Step 5: `experiments/cycle-1/baseline/k6-no-lock.md` 작성**

```markdown
# k6 baseline — no lock (@Version 도입 전)

- 실행일: 2026-04-22
- 시나리오: VUS=100, ITER=1 (= 100명 동시 1회)
- DROP: total_stock=100, available_stock=100 시작
- 앱: 로컬 bootRun (HikariCP max=10 기본)
- MySQL: Docker Compose, InnoDB REPEATABLE_READ(기본)

## k6 출력 요약

| 지표 | 값 |
|------|-----|
| avg  |  ms |
| p50  |  ms |
| p95  |  ms |
| p99  |  ms |
| max  |  ms |
| TPS  |  req/s |
| 2xx rate |  % |
| 4xx rate |  % |
| 5xx rate |  % |

## DB 최종 상태

- available_stock: `{?}`
- reservation count: `{?}`
- 오버셀 관측: yes/no
- 불일치 관측: yes/no (available_stock ≠ 100 - reservation_count)

## 해석

- 이 수치가 Cycle 1의 **baseline**이다.
- 3종 락 각각은 이 수치를 기준으로 p99·TPS·정합성을 비교한다.
- Level 1 정량 목표(다음 Task 1.5)는 이 baseline을 근거로 정의한다.
```

- [ ] **Step 6: 앱 종료, 정리**

```bash
# bootRun이 포그라운드면 Ctrl+C. 백그라운드면:
pkill -f 'bootRun' || true
docker compose down
```

- [ ] **Step 7: 커밋**

```bash
git add experiments/cycle-1/baseline/k6-no-lock.md \
        experiments/cycle-1/baseline/k6-summary.json
git commit -m "docs(experiments): cycle-1 baseline — k6 no-lock TPS/p99 측정"
```

---

### Task 1.5: Level 1 정량 목표 확정 (플랜 문서 갱신)

**Files:**
- Modify: `docs/plans/2026-04-22-cycle-1-concurrency.md` (이 문서 — "Level 1 목표" 섹션의 `{?}` 채우기)

- [ ] **Step 1: baseline 수치 기반 목표 초안 작성**

baseline의 p99를 기준으로 다음 원칙으로 각 락의 목표를 초안:
- **정합성**: 모두 "오버셀 0, availableStock ≥ 0, reservationCount ≤ TOTAL_STOCK" (필수, 고정).
- **p99**: 각 락이 baseline 대비 어느 범위까지 허용되는지. 실무 관행 제안값(이 정도는 보수적, 사용자 합의 필요):
  - OPTIMISTIC: baseline × 2.0 이하 (재시도로 인한 지연 예상)
  - PESSIMISTIC: baseline × 3.0 이하 (락 대기로 직렬화)
  - REDIS_DISTRIBUTED: baseline × 2.0 이하 (락은 빠름)
- **TPS**: 각 락에서 보수적으로 baseline의 `success / (success + fail)` 비율을 회복하는 수준.
- **재시도율(OPTIMISTIC)**: 전체 요청 중 재시도가 발생한 비율 ≤ 60% 초안 (높은 contention 시나리오이므로 현실적).

- [ ] **Step 2: 초안을 사용자에게 제시하고 합의**

사용자와 협의 후 `{?}` 값을 확정. **합의되기 전에는 Chunk 2로 넘어가지 않는다.**

- [ ] **Step 3: 플랜 문서 "Level 1 목표" 섹션 업데이트**

Edit `docs/plans/2026-04-22-cycle-1-concurrency.md` — `{?}` 자리에 합의된 수치 기입. **정성 목표는 그대로** (이미 고정).

- [ ] **Step 4: 커밋**

```bash
git add docs/plans/2026-04-22-cycle-1-concurrency.md
git commit -m "docs(plan): Cycle 1 Level 1 정량 목표 확정 (baseline 기반)"
```

---

### Chunk 1 완료 기준

- [ ] `experiments/cycle-1/baseline/oversell-java-runs.md` 에 5회 분포 기록.
- [ ] `experiments/cycle-1/baseline/k6-no-lock.md` 에 TPS/p99/DB 최종 상태 기록.
- [ ] `scripts/k6/reserve.js` + `scripts/README.md` 커밋.
- [ ] 플랜 문서의 Level 1 정량 목표 `{?}` 전부 채워짐 & 사용자 합의 완료.
- [ ] (Chunk 2 진입 전) test-reviewer는 아직 돌리지 않음 — 이 chunk는 측정이 주, 테스트 변경 없음.

---

## Chunk 2: 낙관적 락 검토 후 배제 (구현 없음)

> **결정 기록 (2026-04-23)**: 원래 Chunk 2 는 "LockStrategy enum + `@Version` + OPTIMISTIC 재시도" 였으나, 구현 도중 **본 유스케이스(재고 차감 = hot row + high contention) 에 낙관적 락이 부적절** 하다고 판단하여 **전면 배제** 로 전환.

### 배제 근거

1. **낙관적 락의 전제는 "충돌이 드물 것"**. 우리 유스케이스는 재고 50 에 100 VU 동시 접근 = 경합률 200%. 전제가 정반대.
2. **재시도 소진 위험**. MAX_RETRIES=5, backoff [0,10,25,50,100]ms 로도 CI 느린 환경에선 일부 스레드가 5회 모두 "UPDATE 경쟁 실패" → 정상 요청 거부 + 테스트 flaky.
3. **실무 판단**: 핫로우엔 직렬화(비관적/Redis) 또는 원자 UPDATE 가 맞는 도구.

### 학습 결론

낙관적 락은 **저경합 유스케이스** (사용자 프로필 수정, 문서 편집, 주문 상태 전이 등) 에서 강함. 핫 리소스엔 비적합.

### 궤적 (git log)

- `12b96d6` — feat: LockStrategy enum + @Version + switch (1회 시도)
- `6dd10ed` — refactor: Executor 분리 + 재시도 루프
- `bb86894` — revert: 낙관적 락 제거 (cleanup)

궤적 자체가 "시도 → 경합 실패 경험 → 배제" 의 증거. 블로그 소재로 보존.

### 후속

- **Chunk 3 (비관적 락) 이 Cycle 1 의 실질적인 첫 락 구현**.
- 비교 매트릭스(Chunk 5) 는 비관/Redis/원자 3종. 낙관적은 "왜 배제했나" 섹션으로만 언급.

---

> 📜 **이하 Task 2.1 ~ 2.5 본문은 이력 보존용 원 계획이며 실제로 실행하지 않았음.**

### Task 2.1: LockStrategy enum + application.yml 설정 + Service switch 뼈대

**Files:**
- Create: `src/main/java/com/ticketreservation/reservation/LockStrategy.java`
- Modify: `src/main/resources/application.yml`
- Modify: `src/main/java/com/ticketreservation/reservation/ReservationService.java`

- [ ] **Step 1: LockStrategy enum**

Create `src/main/java/com/ticketreservation/reservation/LockStrategy.java`:

```java
package com.ticketreservation.reservation;

/**
 * 재고 예약 시 적용할 동시성 전략.
 *
 * <p>Cycle 1에서 3종을 구현·비교.
 * <ul>
 *   <li>{@link #OPTIMISTIC}       — JPA {@code @Version} + 수동 재시도.</li>
 *   <li>{@link #PESSIMISTIC}      — {@code SELECT ... FOR UPDATE}.</li>
 *   <li>{@link #REDIS_DISTRIBUTED} — Redisson {@code RLock} 기반 분산락.</li>
 * </ul>
 *
 * <p>설정: {@code reservation.lock-strategy}. default는 {@link #OPTIMISTIC}.
 */
public enum LockStrategy {
    OPTIMISTIC,
    PESSIMISTIC,
    REDIS_DISTRIBUTED
}
```

- [ ] **Step 2: application.yml 갱신**

Edit `src/main/resources/application.yml`: 파일 말미에 다음 블록 추가:

```yaml
reservation:
  lock-strategy: OPTIMISTIC
```

- [ ] **Step 3: ReservationService switch 뼈대**

Edit `src/main/java/com/ticketreservation/reservation/ReservationService.java` — 기존 내용 대체:

```java
package com.ticketreservation.reservation;

import com.ticketreservation.drop.DropItem;
import com.ticketreservation.drop.DropItemRepository;
import com.ticketreservation.drop.DropNotFoundException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReservationService {

    private final DropItemRepository dropItemRepository;
    private final ReservationRepository reservationRepository;
    private final LockStrategy lockStrategy;

    public ReservationService(
            DropItemRepository dropItemRepository,
            ReservationRepository reservationRepository,
            @Value("${reservation.lock-strategy:OPTIMISTIC}") LockStrategy lockStrategy
    ) {
        this.dropItemRepository = dropItemRepository;
        this.reservationRepository = reservationRepository;
        this.lockStrategy = lockStrategy;
    }

    /**
     * 예약 생성.
     * <p>
     * {@link LockStrategy}에 따라 분기. 각 분기의 의미는 해당 Task에서 구현.
     */
    public Reservation reserve(Long dropItemId, CreateReservationRequest request) {
        return switch (lockStrategy) {
            case OPTIMISTIC         -> reserveOptimistic(dropItemId, request);
            case PESSIMISTIC        -> reservePessimistic(dropItemId, request);
            case REDIS_DISTRIBUTED  -> reserveRedis(dropItemId, request);
        };
    }

    // --- 구현은 이후 Task에서 채움 ---

    Reservation reserveOptimistic(Long dropItemId, CreateReservationRequest request) {
        throw new UnsupportedOperationException("OPTIMISTIC 구현은 Task 2.3에서.");
    }

    Reservation reservePessimistic(Long dropItemId, CreateReservationRequest request) {
        throw new UnsupportedOperationException("PESSIMISTIC 구현은 Chunk 3에서.");
    }

    Reservation reserveRedis(Long dropItemId, CreateReservationRequest request) {
        throw new UnsupportedOperationException("REDIS_DISTRIBUTED 구현은 Chunk 4에서.");
    }

    /**
     * 실제 DB 작업을 수행하는 트랜잭셔널 메서드.
     * <p>
     * OPTIMISTIC에서 재시도 루프가 이 메서드를 호출하고,
     * PESSIMISTIC·REDIS_DISTRIBUTED에서는 lock 획득 후 이 메서드를 호출한다.
     * <p>
     * 주의: self-invocation 시 proxy를 우회하므로 @Transactional이 동작하지 않는다.
     * 재시도/Redis 래핑은 별도 컴포넌트({@link TransactionalReservationExecutor})로 이동한다 —
     * 그 전까진 이 메서드는 placeholder.
     */
    @Transactional
    Reservation reserveInTransaction(Long dropItemId, CreateReservationRequest request) {
        DropItem item = dropItemRepository.findById(dropItemId)
                .orElseThrow(() -> new DropNotFoundException(dropItemId));
        item.decreaseStock(request.quantity());
        Reservation reservation = Reservation.create(
                dropItemId, request.userId(), request.quantity()
        );
        return reservationRepository.save(reservation);
    }
}
```

> **설명**: `reserveInTransaction`은 package-private. self-invocation 문제는 Task 2.2에서 `TransactionalReservationExecutor`로 분리해 해결.

- [ ] **Step 4: 기존 테스트 전체 실행 — Happy path가 아직 OPTIMISTIC 미구현이므로 실패해야 정상**

```bash
./gradlew test
```

Expected: `ReservationHappyPathTest`, `ReservationInsufficientStockTest` FAIL (UnsupportedOperationException). 이 실패는 "TDD Red" 로 간주하며 Task 2.3 Green 후 PASS되어야 한다.

- [ ] **Step 5: 커밋**

```bash
git add src/main/java/com/ticketreservation/reservation/LockStrategy.java \
        src/main/java/com/ticketreservation/reservation/ReservationService.java \
        src/main/resources/application.yml
git commit -m "feat(reservation): LockStrategy enum + ReservationService switch 뼈대

- 3종 전략(OPTIMISTIC/PESSIMISTIC/REDIS_DISTRIBUTED) 타입화
- application.yml: reservation.lock-strategy 기본값 OPTIMISTIC
- 각 분기는 Task별로 구현, 현재는 UnsupportedOperationException"
```

---

### Task 2.2: `@Version` 필드 추가 + 기존 오버셀 테스트 제거 + TransactionalReservationExecutor 분리

**Files:**
- Modify: `src/main/java/com/ticketreservation/drop/DropItem.java`
- Create: `src/main/java/com/ticketreservation/reservation/TransactionalReservationExecutor.java`
- Modify: `src/main/java/com/ticketreservation/reservation/ReservationService.java`
- Delete: `src/test/java/com/ticketreservation/reservation/ReservationConcurrencyTest.java`

- [ ] **Step 1: `@Version` 필드 추가**

Edit `src/main/java/com/ticketreservation/drop/DropItem.java` — 필드 추가:

```java
// import 추가
import jakarta.persistence.Version;

// 필드 추가 (availableStock 아래)
    @Version
    @Column(nullable = false)
    private long version;

// getter 추가
    public long getVersion() { return version; }
```

> Hibernate가 UPDATE 시 `WHERE id=? AND version=?` 를 자동 생성. 동시 수정 시 row가 0건이면 `ObjectOptimisticLockingFailureException`.

- [ ] **Step 2: TransactionalReservationExecutor 분리**

Create `src/main/java/com/ticketreservation/reservation/TransactionalReservationExecutor.java`:

```java
package com.ticketreservation.reservation;

import com.ticketreservation.drop.DropItem;
import com.ticketreservation.drop.DropItemRepository;
import com.ticketreservation.drop.DropNotFoundException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 예약의 DB 작업을 트랜잭션 경계 안에서 수행하는 실행기.
 *
 * <p>{@link ReservationService}가 OPTIMISTIC 재시도 루프 / PESSIMISTIC 락 조회 /
 * REDIS_DISTRIBUTED 분산락 안에서 이 빈을 호출한다.
 * 별도 빈으로 분리한 이유: Spring AOP 프록시는 {@code this} 호출(self-invocation)에
 * 적용되지 않으므로 {@code ReservationService} 내부 호출로는 트랜잭션이 시작되지 않는다.
 *
 * <p>PESSIMISTIC 분기에서는 {@link DropItemRepository#findByIdForUpdate}가 제공되는 Chunk 3에서
 * 추가 메서드({@code reserveWithPessimisticLock})가 이 빈에 붙는다.
 */
@Component
public class TransactionalReservationExecutor {

    private final DropItemRepository dropItemRepository;
    private final ReservationRepository reservationRepository;

    public TransactionalReservationExecutor(
            DropItemRepository dropItemRepository,
            ReservationRepository reservationRepository
    ) {
        this.dropItemRepository = dropItemRepository;
        this.reservationRepository = reservationRepository;
    }

    /**
     * 낙관적 락 경로 — findById (standard) 후 decreaseStock → save.
     * 동시 수정 시 Hibernate가 {@code ObjectOptimisticLockingFailureException} 을 throw.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Reservation reserveWithOptimisticLock(Long dropItemId, CreateReservationRequest request) {
        DropItem item = dropItemRepository.findById(dropItemId)
                .orElseThrow(() -> new DropNotFoundException(dropItemId));
        item.decreaseStock(request.quantity());
        Reservation reservation = Reservation.create(
                dropItemId, request.userId(), request.quantity()
        );
        return reservationRepository.save(reservation);
    }
}
```

> `REQUIRES_NEW`를 쓰는 이유: OPTIMISTIC 분기에서 재시도 루프가 트랜잭션 단위로 완전 분리되도록. 이전 시도의 entity 관리 상태가 다음 시도에 섞이지 않게 한다.

- [ ] **Step 3: ReservationService 를 executor에 위임하도록 변경**

Edit `src/main/java/com/ticketreservation/reservation/ReservationService.java`:

```java
package com.ticketreservation.reservation;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class ReservationService {

    private final TransactionalReservationExecutor executor;
    private final LockStrategy lockStrategy;

    public ReservationService(
            TransactionalReservationExecutor executor,
            @Value("${reservation.lock-strategy:OPTIMISTIC}") LockStrategy lockStrategy
    ) {
        this.executor = executor;
        this.lockStrategy = lockStrategy;
    }

    public Reservation reserve(Long dropItemId, CreateReservationRequest request) {
        return switch (lockStrategy) {
            case OPTIMISTIC         -> reserveOptimistic(dropItemId, request);
            case PESSIMISTIC        -> reservePessimistic(dropItemId, request);
            case REDIS_DISTRIBUTED  -> reserveRedis(dropItemId, request);
        };
    }

    Reservation reserveOptimistic(Long dropItemId, CreateReservationRequest request) {
        // Task 2.3에서 재시도 루프 구현. 지금은 1회 시도.
        return executor.reserveWithOptimisticLock(dropItemId, request);
    }

    Reservation reservePessimistic(Long dropItemId, CreateReservationRequest request) {
        throw new UnsupportedOperationException("PESSIMISTIC 구현은 Chunk 3에서.");
    }

    Reservation reserveRedis(Long dropItemId, CreateReservationRequest request) {
        throw new UnsupportedOperationException("REDIS_DISTRIBUTED 구현은 Chunk 4에서.");
    }
}
```

> 이 시점에 `DropItemRepository`/`ReservationRepository` 의 직접 의존은 `ReservationService` 에서 사라진다. 리포지토리는 `TransactionalReservationExecutor` 만 갖고 있다.

- [ ] **Step 4: 기존 오버셀 재현 테스트 삭제**

```bash
rm src/test/java/com/ticketreservation/reservation/ReservationConcurrencyTest.java
```

> 이유: `@Version` 도입 후 "오버셀 재현"은 재현 자체가 불가능 — 동시 수정 시 한쪽이 `OptimisticLockingFailureException`으로 실패하므로. baseline 수치는 `experiments/cycle-1/baseline/oversell-runs.md` 에 보존됨. git log로 test 원본 복원 가능.

- [ ] **Step 5: 컴파일 + 기존 테스트 (OPTIMISTIC 1회 시도 모드) 실행**

```bash
./gradlew test
```

Expected:
- `ReservationHappyPathTest` PASS (1회 시도로 충분).
- `ReservationInsufficientStockTest` PASS.
- `DropItemRepositoryTest` PASS (`@Version` 추가됐지만 단일 스레드이므로 버전 충돌 없음).
- `TicketReservationApplicationTests` PASS.
- `ReservationConcurrencyTest` 더 이상 없음 — 실행되지 않음.

- [ ] **Step 6: test-reviewer 호출**

테스트 **삭제** 자체는 커밋 대상이므로 호출. 리뷰 요청 포인트:
- baseline 수치가 experiments/ 에 보존됐는지.
- 삭제로 인한 커버리지 gap이 있는지 (없어야 함 — 후속 Task 2.4의 Optimistic 테스트가 동일 시나리오 커버).

- [ ] **Step 7: 커밋**

```bash
git add src/main/java/com/ticketreservation/drop/DropItem.java \
        src/main/java/com/ticketreservation/reservation/TransactionalReservationExecutor.java \
        src/main/java/com/ticketreservation/reservation/ReservationService.java
git rm src/test/java/com/ticketreservation/reservation/ReservationConcurrencyTest.java
git commit -m "feat(drop): @Version 도입 + 예약 실행기 분리

- DropItem.version long + @Version (Hibernate 낙관적 락 활성화)
- TransactionalReservationExecutor 로 DB 작업 격리 (self-invocation 우회 대비)
- Cycle 0의 오버셀 재현 테스트 제거 (@Version 도입으로 재현 불가; baseline 수치는 experiments/ 보존)"
```

---

### Task 2.3: OPTIMISTIC 재시도 구현

**Files:**
- Modify: `src/main/java/com/ticketreservation/reservation/ReservationService.java`

- [ ] **Step 1: 재시도 루프 구현**

Edit `ReservationService.reserveOptimistic`:

```java
import org.springframework.orm.ObjectOptimisticLockingFailureException;

// ... (필드/생성자는 기존 유지)

private static final int MAX_RETRIES = 5;
private static final long[] BACKOFF_MS = {0L, 10L, 25L, 50L, 100L};

Reservation reserveOptimistic(Long dropItemId, CreateReservationRequest request) {
    ObjectOptimisticLockingFailureException lastFailure = null;
    for (int attempt = 0; attempt < MAX_RETRIES; attempt++) {
        if (attempt > 0) {
            sleepQuiet(BACKOFF_MS[attempt]);
        }
        try {
            return executor.reserveWithOptimisticLock(dropItemId, request);
        } catch (ObjectOptimisticLockingFailureException e) {
            lastFailure = e;
            // 다음 반복으로 재시도
        }
    }
    throw lastFailure;
}

private static void sleepQuiet(long ms) {
    if (ms <= 0) return;
    try {
        Thread.sleep(ms);
    } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new RuntimeException(e);
    }
}
```

**설계 메모**:
- `MAX_RETRIES=5`, backoff `[0, 10, 25, 50, 100] ms` — 총 대기 185ms 수준. baseline 측정 후 조정 가능.
- 모든 재시도 실패 시 마지막 예외를 re-throw. 호출자(컨트롤러 → GlobalExceptionHandler)는 500으로 응답 (INTERNAL_ERROR) — OPTIMISTIC 실패는 재고 부족(409)이 아니라 경합 소진.
- `InsufficientStockException`은 이 루프 안에서 발생해도 **재시도하지 않고 바로 전파** — 재고 부족은 재시도로 해결되지 않는다. 이 예외는 `BusinessException` 상속이라 `ObjectOptimisticLockingFailureException` catch에 걸리지 않으므로 자연스럽게 올바른 동작.

- [ ] **Step 2: 빌드/기존 테스트 확인**

```bash
./gradlew test
```

Expected: 기존 테스트 모두 PASS.

- [ ] **Step 3: 커밋**

```bash
git add src/main/java/com/ticketreservation/reservation/ReservationService.java
git commit -m "feat(reservation): OPTIMISTIC 전략 재시도 루프

- max 5회 + 고정 backoff [0,10,25,50,100]ms
- ObjectOptimisticLockingFailureException만 재시도, InsufficientStockException은 즉시 전파
- 실패 소진 시 최종 예외 re-throw (GlobalExceptionHandler가 500으로 응답)"
```

---

### Task 2.4: Optimistic Lock 동시성 테스트 (TDD: Red → Green 확인 → 리뷰)

**Files:**
- Create: `src/test/java/com/ticketreservation/reservation/ReservationOptimisticLockConcurrencyTest.java`

- [ ] **Step 1: 실패 테스트 먼저 작성 — 시간순 TDD이지만, Task 2.3 구현이 이미 있으므로 이 테스트는 바로 PASS해야 정상. 즉 "존재 자체가 회귀 방지".**

Create `src/test/java/com/ticketreservation/reservation/ReservationOptimisticLockConcurrencyTest.java`:

```java
package com.ticketreservation.reservation;

import com.ticketreservation.drop.DropItem;
import com.ticketreservation.drop.DropItemRepository;
import com.ticketreservation.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Cycle 1 — OPTIMISTIC(JPA @Version + 재시도) 동시성 검증.
 * <p>
 * 기대:
 *   - 오버셀 0 (success ≤ TOTAL_STOCK, availableStock ≥ 0).
 *   - 재시도 덕에 전체 요청 중 성공은 TOTAL_STOCK 와 동일 (경합 모두 해소).
 *   - 실패(재시도 소진)는 0 또는 매우 적음 — MAX_RETRIES=5, contention 심할 시 일부 발생 가능.
 *     CI 안정성을 위해 "failure ≤ (THREADS - TOTAL_STOCK) + N" 여유를 둔다.
 */
@TestPropertySource(properties = "reservation.lock-strategy=OPTIMISTIC")
class ReservationOptimisticLockConcurrencyTest extends IntegrationTestBase {

    @Autowired ReservationService reservationService;
    @Autowired DropItemRepository dropItemRepository;
    @Autowired ReservationRepository reservationRepository;

    DropItem item;

    private static final int TOTAL_STOCK = 50;
    private static final int THREADS = 100;
    private static final int QUANTITY_PER_REQUEST = 1;

    @BeforeEach
    void setUp() {
        reservationRepository.deleteAll();
        dropItemRepository.deleteAll();
        item = dropItemRepository.save(DropItem.create("한정판 OPTIMISTIC", TOTAL_STOCK));
    }

    @Test
    @DisplayName("OPTIMISTIC: 동시 100 요청, 재고 50 → 오버셀 없음 + 성공 = 50 + availableStock = 0")
    void optimisticLock_preventsOverSell() throws Exception {
        // Given: 재고 50개, 동시 100 요청
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(THREADS);

        ExecutorService executor = Executors.newFixedThreadPool(THREADS);
        AtomicInteger success = new AtomicInteger();
        AtomicInteger insufficientStock = new AtomicInteger();
        AtomicInteger optimisticFail = new AtomicInteger();
        AtomicInteger other = new AtomicInteger();

        for (int i = 0; i < THREADS; i++) {
            final int index = i;
            executor.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    reservationService.reserve(
                            item.getId(),
                            new CreateReservationRequest("user-" + index, QUANTITY_PER_REQUEST)
                    );
                    success.incrementAndGet();
                } catch (com.ticketreservation.drop.InsufficientStockException e) {
                    insufficientStock.incrementAndGet();
                } catch (org.springframework.orm.ObjectOptimisticLockingFailureException e) {
                    optimisticFail.incrementAndGet();
                } catch (Throwable t) {
                    other.incrementAndGet();
                } finally {
                    done.countDown();
                }
            });
        }

        // When: barrier 해제, 동시 시작
        assertThat(ready.await(5, TimeUnit.SECONDS))
                .as("모든 스레드가 ready barrier 까지 도달해야 한다")
                .isTrue();
        start.countDown();
        assertThat(done.await(60, TimeUnit.SECONDS))
                .as("모든 스레드가 60초 안에 완료되어야 한다 (재시도 포함)")
                .isTrue();
        executor.shutdownNow();

        DropItem reloaded = dropItemRepository.findById(item.getId()).orElseThrow();
        int reservationCount = reservationRepository.findAllByDropItemId(item.getId()).size();

        // Then: 정합성 단언
        assertThat(success.get())
                .as("성공 건수는 총 재고를 초과할 수 없다. success=%d, insufficient=%d, optimisticFail=%d, other=%d",
                        success.get(), insufficientStock.get(), optimisticFail.get(), other.get())
                .isEqualTo(TOTAL_STOCK);
        assertThat(reloaded.getAvailableStock())
                .as("가용 재고는 0이어야 한다")
                .isEqualTo(0);
        assertThat(reservationCount)
                .as("DB reservation row 수는 success 와 같아야 한다")
                .isEqualTo(TOTAL_STOCK);

        // Then: 실패 분류 단언
        assertThat(insufficientStock.get() + optimisticFail.get())
                .as("성공 외 나머지는 재고 부족(기대됨) 또는 optimistic 소진. other 예외는 0이어야 한다. other=%d",
                        other.get())
                .isEqualTo(THREADS - TOTAL_STOCK);
        assertThat(other.get())
                .as("예기치 못한 예외 없음")
                .isZero();
    }
}
```

**설계 메모**:
- 정합성 단언은 `success == 50 && availableStock == 0 && reservationCount == 50` 3축.
- 실패 분류: `InsufficientStockException` + `ObjectOptimisticLockingFailureException` = `THREADS - TOTAL_STOCK` (= 50). 이 수치 단언이 중요 — OPTIMISTIC 재시도가 "전부 성공 50 + 모두 재고 부족으로 정상 실패 50"이 이상적 경로.
- `other.get() == 0` 단언으로 예기치 못한 런타임 이슈(Redis 등)를 걸러낸다.

- [ ] **Step 2: 실행**

```bash
./gradlew test --tests "com.ticketreservation.reservation.ReservationOptimisticLockConcurrencyTest"
```

Expected: PASS. 만약 `other.get() > 0` 또는 assertion fail 시 — DB connection pool 설정 확인(HikariCP max=10에 100 스레드이면 커넥션 대기 중 Timeout 가능). Task 1.4의 baseline과 동일 조건이므로 같은 설정에서 PASS되어야 함.

> **CI 안정성 대비**: 만약 CI에서 간헐적 실패(재시도 소진으로 `optimisticFail` > 기대)가 관측되면, `MAX_RETRIES`를 7-8로 늘리거나 backoff 지수화. 최초 1회 통과 후 관측한다.

- [ ] **Step 3: test-reviewer 호출**

`ReservationOptimisticLockConcurrencyTest.java` 리뷰. 요청 포인트:
- Given/When/Then 한글 주석 준수.
- 경합 실패 분류(InsufficientStock vs OptimisticLockingFailure vs Other)가 올바른지.
- 재시도 로직의 회귀 포착이 가능한지 (MAX_RETRIES가 0으로 바뀌면 이 테스트가 실패하는가? 그렇다).
- timeout 60s 가 적절한가.

CRITICAL 없으면 진행.

- [ ] **Step 4: 전체 테스트 실행 & 초록 확인**

```bash
./gradlew test
```

Expected: 9건 이상 모두 PASS (기존 8 + Optimistic Concurrency 1).

- [ ] **Step 5: 커밋**

```bash
git add src/test/java/com/ticketreservation/reservation/ReservationOptimisticLockConcurrencyTest.java
git commit -m "test(reservation): OPTIMISTIC 락 동시성 회귀 방지

- TOTAL_STOCK=50, THREADS=100 시나리오
- 정합성: success==50 && availableStock==0 && reservationCount==50
- 실패 분류: InsufficientStock + OptimisticFail == 50, Other == 0"
```

---

### Task 2.5: OPTIMISTIC k6 재측정

**Files:**
- Create: `experiments/cycle-1/optimistic/k6.md`
- Create: `experiments/cycle-1/optimistic/k6-summary.json`
- Create: `experiments/cycle-1/optimistic/notes.md`

- [ ] **Step 1: 앱 기동 (OPTIMISTIC 전략, default이므로 설정 변경 불필요)**

```bash
docker compose up -d
./gradlew bootRun &
```

- [ ] **Step 2: DB 초기화 + seed (version 컬럼 포함)**

```bash
docker exec -it tr-mysql mysql -uapp -papp ticket_reservation -e \
  "TRUNCATE TABLE reservation; \
   DELETE FROM drop_item; \
   INSERT INTO drop_item (name, total_stock, available_stock, version, created_at, updated_at) \
   VALUES ('k6-optimistic', 100, 100, 0, NOW(), NOW());"
```

id 확인:
```bash
docker exec -it tr-mysql mysql -uapp -papp ticket_reservation -e \
  "SELECT id FROM drop_item;"
```

- [ ] **Step 3: k6 실행**

```bash
VUS=100 ITER=1 DROP_ID=<id> \
  k6 run scripts/k6/reserve.js \
    --summary-export experiments/cycle-1/optimistic/k6-summary.json
```

- [ ] **Step 4: DB 최종 상태 확인**

```bash
docker exec -it tr-mysql mysql -uapp -papp ticket_reservation -e \
  "SELECT available_stock, version FROM drop_item; SELECT COUNT(*) FROM reservation;"
```

**기대값**: available_stock = 0, reservation count = 100 (재고 100 > THREADS 100 아님 — 재고가 더 많아 전부 성공 예상).

> 재고가 100인 이유: baseline과 동일 조건을 맞추되, OPTIMISTIC에서 "재시도 성공률"을 관측하기 위함. 전부 성공이 이상적 경로.

- [ ] **Step 5: 로그에서 재시도 건수 관측 (앱 로그)**

현재는 재시도가 조용히 일어난다 (로깅 없음). 재측정용으로 일회성 관측이 필요하면, `reserveOptimistic` 내부에 임시 `System.out.println("[opt-retry] attempt=" + attempt)` 추가해 재측정 후 제거 — 또는 Task 2.3에서 미리 `Logger.debug("...")` 넣어도 됨. **기본 플랜은 로깅 없이 k6 수치만 수집 + 앱 로그 grep `ObjectOptimisticLockingFailureException` 로 대체**. debug 레벨 활성화하면 Hibernate가 내는 exception trace가 카운팅 대체가 됨.

간단 방법: `application.yml` 임시 편집:
```yaml
logging:
  level:
    org.hibernate.engine.jdbc.batch.internal.BatchingBatch: DEBUG
    org.springframework.orm.jpa: DEBUG
```

또는 재측정 후 DB의 `version` 값을 통해 "몇 번의 UPDATE가 성공했는지" 추정. 재시도로 인한 UPDATE는 매번 version을 증가시키므로 최종 version == 성공 UPDATE 수 == reservation count.

- [ ] **Step 6: `experiments/cycle-1/optimistic/k6.md` 작성**

```markdown
# k6 — OPTIMISTIC (JPA @Version + 재시도)

- 실행일: 2026-04-22
- 시나리오: VUS=100, ITER=1
- DROP: total_stock=100
- 전략: OPTIMISTIC (MAX_RETRIES=5, backoff [0,10,25,50,100]ms)

## k6 출력 요약

| 지표 | 값 | baseline 대비 |
|------|-----|--------------|
| avg  |     |              |
| p95  |     |              |
| p99  |     |              |
| max  |     |              |
| TPS  |     |              |
| 2xx rate |  |              |
| 4xx rate |  |              |

## DB 최종 상태

- available_stock: `{?}`
- reservation count: `{?}`
- version: `{?}` (≈ 성공 UPDATE 수)

## 재시도 관측

- `Σ(successful_updates - unique_successes)` = 재시도로 성공한 횟수. version - reservation_count 로 근사 가능.
- 추정 재시도율: `{?}`

## 해석

- p99가 baseline 대비 `{?}` 증가 — 재시도 backoff + lock loss 감지 오버헤드.
- 정합성 100% 달성 (available_stock == 0 or expected value).
- Level 1 목표 OPTIMISTIC p99 ≤ `{목표값}` 대비 `{달성/미달성}`.
```

- [ ] **Step 7: `experiments/cycle-1/optimistic/notes.md` 작성**

자유 형식 관찰 노트. 특이점:
- 재시도 분포 (로그 grep 결과).
- 예외 유형 (ObjectOptimisticLockingFailureException vs StaleStateException 등 Hibernate 계열).
- bootRun 콘솔에서 눈에 띈 WARN/ERROR.

- [ ] **Step 8: 앱 종료, docker compose down**

```bash
pkill -f 'bootRun' || true
docker compose down
```

- [ ] **Step 9: 커밋**

```bash
git add experiments/cycle-1/optimistic/
git commit -m "docs(experiments): cycle-1 OPTIMISTIC k6 측정 + 재시도 관찰 노트"
```

---

### Chunk 2 완료 기준

- [ ] `LockStrategy` enum + `@Version` + `TransactionalReservationExecutor` + OPTIMISTIC 재시도 구현.
- [ ] 기존 `ReservationConcurrencyTest` 삭제 (baseline 보존 확인).
- [ ] `ReservationOptimisticLockConcurrencyTest` PASS + test-reviewer 통과.
- [ ] `experiments/cycle-1/optimistic/k6.md` 수치 채움.
- [ ] OPTIMISTIC의 정량 Level 1 목표(Task 1.5) 대비 **달성/미달성 명시**. 미달성 시 다음 chunk 진입 전 원인 분석.

---

## Chunk 3: PESSIMISTIC 락 (`SELECT ... FOR UPDATE`)

> **Chunk 목적**: 비관적 락으로 분기를 구현하고, OPTIMISTIC과 TPS/p99/재시도 비교. MySQL InnoDB REPEATABLE_READ 기본 격리 수준에서 `SELECT FOR UPDATE`의 next-key lock 동작과 deadlock 가능성을 관찰한다.

### Task 3.1: Repository + Executor + Service 분기

**Files:**
- Modify: `src/main/java/com/ticketreservation/drop/DropItemRepository.java`
- Modify: `src/main/java/com/ticketreservation/reservation/TransactionalReservationExecutor.java`
- Modify: `src/main/java/com/ticketreservation/reservation/ReservationService.java`

- [ ] **Step 1: Repository에 `findByIdForUpdate` 추가**

Edit `src/main/java/com/ticketreservation/drop/DropItemRepository.java`:

```java
package com.ticketreservation.drop;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.QueryHints;

import java.util.Optional;

public interface DropItemRepository extends JpaRepository<DropItem, Long> {

    /**
     * {@code SELECT ... FOR UPDATE} 로 행 단위 배타 락을 건 조회.
     * <p>
     * 동시 호출 시 첫 트랜잭션이 락을 쥐고, 이후 트랜잭션은 락 해제까지 블로킹.
     * MySQL InnoDB REPEATABLE_READ 에선 gap + record lock (next-key lock)이 걸린다.
     * <p>
     * {@code jakarta.persistence.lock.timeout} 은 ms 단위. 3초 초과 시 {@code LockTimeoutException}.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints({@QueryHint(name = "jakarta.persistence.lock.timeout", value = "3000")})
    Optional<DropItem> findByIdForUpdate(Long id);
}
```

> **Spring Data JPA 주의**: `findByIdForUpdate`는 관례상 derived query name으로 해석되지 않으므로 명시적으로 작동. 만약 메서드 이름 규칙 충돌이 의심되면 `@Query("select d from DropItem d where d.id = :id")` 를 붙여 강제.

- [ ] **Step 2: Executor에 `reserveWithPessimisticLock` 추가**

Edit `src/main/java/com/ticketreservation/reservation/TransactionalReservationExecutor.java` — 메서드 추가:

```java
    /**
     * 비관적 락 경로 — SELECT FOR UPDATE 로 조회 후 차감/저장.
     * 트랜잭션 커밋 시점에 락 해제.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Reservation reserveWithPessimisticLock(Long dropItemId, CreateReservationRequest request) {
        DropItem item = dropItemRepository.findByIdForUpdate(dropItemId)
                .orElseThrow(() -> new DropNotFoundException(dropItemId));
        item.decreaseStock(request.quantity());
        Reservation reservation = Reservation.create(
                dropItemId, request.userId(), request.quantity()
        );
        return reservationRepository.save(reservation);
    }
```

- [ ] **Step 3: Service의 PESSIMISTIC 분기 구현**

Edit `src/main/java/com/ticketreservation/reservation/ReservationService.java`:

```java
Reservation reservePessimistic(Long dropItemId, CreateReservationRequest request) {
    return executor.reserveWithPessimisticLock(dropItemId, request);
}
```

- [ ] **Step 4: 빌드**

```bash
./gradlew compileJava compileTestJava
```

Expected: PASS.

- [ ] **Step 5: 커밋**

```bash
git add src/main/java/com/ticketreservation/drop/DropItemRepository.java \
        src/main/java/com/ticketreservation/reservation/TransactionalReservationExecutor.java \
        src/main/java/com/ticketreservation/reservation/ReservationService.java
git commit -m "feat(reservation): PESSIMISTIC 전략 (SELECT FOR UPDATE)

- DropItemRepository.findByIdForUpdate — LockModeType.PESSIMISTIC_WRITE + 3s lock timeout
- TransactionalReservationExecutor.reserveWithPessimisticLock
- ReservationService PESSIMISTIC 분기 — 재시도 없이 단일 트랜잭션 내 락 획득"
```

---

### Task 3.2: Pessimistic Lock 동시성 테스트

**Files:**
- Create: `src/test/java/com/ticketreservation/reservation/ReservationPessimisticLockConcurrencyTest.java`

- [ ] **Step 1: 테스트 작성**

```java
package com.ticketreservation.reservation;

import com.ticketreservation.drop.DropItem;
import com.ticketreservation.drop.DropItemRepository;
import com.ticketreservation.drop.InsufficientStockException;
import com.ticketreservation.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Cycle 1 — PESSIMISTIC(SELECT FOR UPDATE) 동시성 검증.
 * <p>
 * 기대:
 *   - 오버셀 0, success = TOTAL_STOCK, 나머지는 InsufficientStockException.
 *   - 재시도 불필요 (락으로 직렬화되므로 버전 충돌 없음).
 *   - p99는 OPTIMISTIC보다 높을 가능성 (락 대기), TPS는 낮을 가능성 (직렬화).
 */
@TestPropertySource(properties = "reservation.lock-strategy=PESSIMISTIC")
class ReservationPessimisticLockConcurrencyTest extends IntegrationTestBase {

    @Autowired ReservationService reservationService;
    @Autowired DropItemRepository dropItemRepository;
    @Autowired ReservationRepository reservationRepository;

    DropItem item;

    private static final int TOTAL_STOCK = 50;
    private static final int THREADS = 100;
    private static final int QUANTITY_PER_REQUEST = 1;

    @BeforeEach
    void setUp() {
        reservationRepository.deleteAll();
        dropItemRepository.deleteAll();
        item = dropItemRepository.save(DropItem.create("한정판 PESSIMISTIC", TOTAL_STOCK));
    }

    @Test
    @DisplayName("PESSIMISTIC: 동시 100 요청, 재고 50 → 오버셀 없음 + 성공 = 50 + availableStock = 0")
    void pessimisticLock_preventsOverSell() throws Exception {
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(THREADS);

        ExecutorService executor = Executors.newFixedThreadPool(THREADS);
        AtomicInteger success = new AtomicInteger();
        AtomicInteger insufficient = new AtomicInteger();
        AtomicInteger other = new AtomicInteger();

        for (int i = 0; i < THREADS; i++) {
            final int index = i;
            executor.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    reservationService.reserve(
                            item.getId(),
                            new CreateReservationRequest("user-" + index, QUANTITY_PER_REQUEST)
                    );
                    success.incrementAndGet();
                } catch (InsufficientStockException e) {
                    insufficient.incrementAndGet();
                } catch (Throwable t) {
                    other.incrementAndGet();
                } finally {
                    done.countDown();
                }
            });
        }

        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        assertThat(done.await(60, TimeUnit.SECONDS))
                .as("모든 스레드가 60초 안에 완료되어야 한다 (락 대기 포함)")
                .isTrue();
        executor.shutdownNow();

        DropItem reloaded = dropItemRepository.findById(item.getId()).orElseThrow();
        int reservationCount = reservationRepository.findAllByDropItemId(item.getId()).size();

        assertThat(success.get())
                .as("success=%d, insufficient=%d, other=%d",
                        success.get(), insufficient.get(), other.get())
                .isEqualTo(TOTAL_STOCK);
        assertThat(reloaded.getAvailableStock()).isEqualTo(0);
        assertThat(reservationCount).isEqualTo(TOTAL_STOCK);
        assertThat(insufficient.get()).isEqualTo(THREADS - TOTAL_STOCK);
        assertThat(other.get())
                .as("락 타임아웃 등 예상 외 실패 0 기대. 발생 시 HikariCP/lock-timeout 설정 재검토")
                .isZero();
    }
}
```

- [ ] **Step 2: 실행**

```bash
./gradlew test --tests "com.ticketreservation.reservation.ReservationPessimisticLockConcurrencyTest"
```

Expected: PASS. 실패 시 HikariCP 풀 크기 부족으로 락 타임아웃이 발생할 수 있다. `application-test.yml`에:

```yaml
spring:
  datasource:
    hikari:
      maximum-pool-size: 30
```

를 추가하면 대부분 해결. (pool=10이면 연결 30개 이상 대기 시 connection timeout.)

- [ ] **Step 3: test-reviewer 호출**

리뷰 포인트:
- 정합성 3축 (success == 50 && availableStock == 0 && reservationCount == 50).
- `other.get() == 0` 단언이 락 타임아웃 회귀를 잡는지.
- timeout 60s가 적절한지 (락 대기로 직렬화 → 느릴 수 있음).

- [ ] **Step 4: 전체 테스트 PASS**

```bash
./gradlew test
```

- [ ] **Step 5: 커밋**

```bash
git add src/test/java/com/ticketreservation/reservation/ReservationPessimisticLockConcurrencyTest.java
# (필요 시) src/test/resources/application-test.yml
git commit -m "test(reservation): PESSIMISTIC 락 동시성 회귀 방지"
```

---

### Task 3.3: PESSIMISTIC k6 재측정 + 격리 수준 노트

**Files:**
- Create: `experiments/cycle-1/pessimistic/k6.md`
- Create: `experiments/cycle-1/pessimistic/k6-summary.json`
- Create: `experiments/cycle-1/pessimistic/isolation-level.md`
- Create: `experiments/cycle-1/pessimistic/deadlock-observation.md`

- [ ] **Step 1: 앱 기동 (PESSIMISTIC 전략으로)**

```bash
docker compose up -d
RESERVATION_LOCK_STRATEGY=PESSIMISTIC ./gradlew bootRun &
```

또는 application.yml 편집(임시):
```yaml
reservation:
  lock-strategy: PESSIMISTIC
```

> Spring Boot의 relaxed binding: `RESERVATION_LOCK_STRATEGY` env 로 override 가능. k6 측정 중에만 override하고 끝나면 환경변수 해제.

- [ ] **Step 2: DB seed + k6 실행**

```bash
docker exec -it tr-mysql mysql -uapp -papp ticket_reservation -e \
  "TRUNCATE TABLE reservation; DELETE FROM drop_item; \
   INSERT INTO drop_item (name, total_stock, available_stock, version, created_at, updated_at) \
   VALUES ('k6-pessimistic', 100, 100, 0, NOW(), NOW());"

VUS=100 ITER=1 DROP_ID=<id> \
  k6 run scripts/k6/reserve.js \
    --summary-export experiments/cycle-1/pessimistic/k6-summary.json
```

- [ ] **Step 3: DB 최종 상태 확인 + `experiments/cycle-1/pessimistic/k6.md` 작성**

(Optimistic과 동일 포맷)

- [ ] **Step 4: 격리 수준 + next-key lock 관찰 (`isolation-level.md`)**

```bash
docker exec -it tr-mysql mysql -uapp -papp ticket_reservation -e \
  "SELECT @@transaction_isolation;"
# 기대: REPEATABLE-READ (InnoDB 기본)

# 락 획득 중 상태 관찰: k6 실행 중 별도 세션에서
docker exec -it tr-mysql mysql -uapp -papp ticket_reservation -e \
  "SELECT * FROM performance_schema.data_locks WHERE object_name='drop_item';"
```

관찰 결과(LOCK_TYPE, LOCK_MODE=X,GAP or X,REC_NOT_GAP 등)를 문서에 기록.

기록 포맷:
```markdown
# MySQL InnoDB — PESSIMISTIC 락 관찰

- `@@transaction_isolation`: REPEATABLE-READ (InnoDB 기본)
- `SELECT ... FOR UPDATE` 시 획득되는 락:
  - LOCK_TYPE: RECORD
  - LOCK_MODE: X,REC_NOT_GAP (primary key 인덱스 조회)
  - GAP 여부: ...
- next-key lock 관찰: 부수 인덱스 없으므로 record lock만 발생 (예상).
- READ_COMMITTED로 낮추면?: (선택 실험) gap lock 사라짐.

## 해석
...
```

- [ ] **Step 5: deadlock 재현 시도 (`deadlock-observation.md`)**

단일 drop에 대한 SELECT FOR UPDATE는 deadlock을 일으키기 어렵다. deadlock은 락 획득 순서가 교차할 때 발생. 이 프로젝트 시나리오에서는 모든 트랜잭션이 같은 drop id를 락하므로 **큐잉만 발생, deadlock 없음**.

deadlock을 의도적으로 재현하려면 2개의 drop_item을 교차 락하는 시나리오가 필요 — Cycle 1 범위를 넘으므로 **"미관측" + "재현 조건 정리"만 문서화**한다.

```markdown
# deadlock 재현 관찰

## 본 시나리오에서
- 단일 drop_item 대상 SELECT FOR UPDATE → 큐잉만 발생, deadlock 미관측.

## deadlock 재현 조건 (정리)
- Tx1: lock(A) → lock(B)
- Tx2: lock(B) → lock(A)
- → InnoDB는 victim을 골라 `Deadlock found` 예외 throw.

## 이 프로젝트에서 deadlock이 실제로 발생할 수 있는 지점
- Cycle 3에서 Reservation + Payment + Order 등 다중 엔티티 업데이트 시 가능.
- 현재 Cycle 1 범위 아님.
```

- [ ] **Step 6: 앱 종료, 커밋**

```bash
pkill -f 'bootRun' || true
docker compose down

git add experiments/cycle-1/pessimistic/
git commit -m "docs(experiments): cycle-1 PESSIMISTIC k6 측정 + 격리/락 관찰 + deadlock 정리"
```

---

### Chunk 3 완료 기준

- [ ] PESSIMISTIC 분기 구현 + 테스트 PASS + test-reviewer 통과.
- [ ] `experiments/cycle-1/pessimistic/{k6.md, isolation-level.md, deadlock-observation.md}` 작성.
- [ ] PESSIMISTIC의 Level 1 정량 목표 대비 달성/미달성 명시.

---

## Chunk 4: Redis 분산락 검토 후 배제 (구현 없음)

> **결정 기록 (2026-04-23)**: 원래 Chunk 4 는 "Redisson 분산락 구현 + 측정" 이었으나, 설계 논의 중 **본 유스케이스(단일 DB · 단일 서비스, hot row 재고 차감) 에 Redis 분산락이 부적합** 하다고 판단하여 **전면 배제** 로 전환.

### 배제 근거

1. **단일 DB · 단일 서비스 환경에서 PESSIMISTIC (SELECT FOR UPDATE) 이 이미 완결된 해법**. 모든 앱 인스턴스가 같은 DB 에 접근하므로, DB 행락이 그 자체로 인스턴스 간 직렬화까지 보장한다. Redis 층 추가로 얻는 정합성 이득은 0.
2. **Redis 분산락 단독 사용은 split-brain 위험 내포**. lease 기반이라 GC pause / 네트워크 지연 / lease 만료 중 작업 지연 시 두 스레드가 동시에 크리티컬 섹션에 진입할 수 있음. watchdog 으로 완화 가능하지만 근본 제거 안 됨. 우리 시나리오(재고 차감)는 정합성이 핵심이라 이 위험을 감수할 근거 없음.
3. **Redis + 행락 병행(2중 방어) 은 redundant**. DB 행락이 이미 직렬화 보장하는데 Redis 층을 추가로 둘 실무 이유 없음. Redis 층의 "DB 커넥션 풀 절약" 이점도 행락을 같이 걸면 사라짐.
4. **Redis 분산락의 본래 용도는 다름**. 다중 DB / sharded DB, DB 외 자원 조율(cron leader 선출, 외부 API 레이트 제한), 서비스 메시 수준 조율, 오래 걸리는 배타 작업 등. 우리 유스케이스(단일 DB row 직렬화) 는 이 중 어떤 것에도 해당 안 됨.

### 학습 결론

Redis 분산락은 **"이 프로젝트 재고 차감 유스케이스" 에 맞는 도구가 아니다**. 낙관적 락이 "경합률 높을 때 부적합" 이었던 것처럼, 분산락도 "본래 용도 밖에서 억지로 쓰면 득보다 실이 큰" 도구.

실무 시니어 관점: **도구 선택은 "3종 비교" 같은 교재적 프레임으로 하지 않고, 유스케이스의 실제 요구(분산성 · 정합성 · 성능 · 운영 복잡도)로 평가해야 한다.**

### 후속

- **Cycle 1 실제 구현**: PESSIMISTIC 1종 (완료) + Chunk 5 에서 ATOMIC_CONDITIONAL_UPDATE 추가로 **2종 비교**.
- Redis 는 **Cycle 3 (캐시 · MQ · 장애 대응)** 에서 본래 용도(재고 캐시, 이벤트 Stream, Pub/Sub)로 도입 예정.
- 향후 **다중 DB / sharded / 다중 서비스 환경** 이 생기면 그때 Redis 분산락 재평가.

### 블로그 서술 지점

"Cycle 1 락 3종 비교를 원래 계획했으나 실제로는:
- 낙관적 락 — hot row 전제 불일치로 배제 (Chunk 2)
- 비관적 락 — 채택
- Redis 분산락 — 단일 DB · 단일 서비스 환경에서 PESSIMISTIC 과 대비되는 이점 없음, 또는 (pure 사용 시) split-brain 위험으로 배제

**실제 구현은 1종 (+ Chunk 5 의 ATOMIC)**. '3종 비교' 프레임을 강행하기보다 '도구 선택 기준' 을 기록하는 것이 포트폴리오 가치가 높다."

---

> 📜 **이하 Task 4.x 본문은 이력 보존용 원 계획이며 실제로 실행하지 않았음.**

### Task 4.1: Redisson 의존 + Redis Testcontainer + application.yml

**Files:**
- Modify: `build.gradle.kts`
- Modify: `src/main/resources/application.yml`
- Create: `src/main/java/com/ticketreservation/common/RedissonConfig.java`
- Modify: `src/test/java/com/ticketreservation/support/IntegrationTestBase.java`

- [ ] **Step 1: build.gradle.kts에 의존 추가**

Edit `build.gradle.kts` `dependencies` 블록에 추가:

```kotlin
implementation("org.springframework.boot:spring-boot-starter-data-redis")
implementation("org.redisson:redisson-spring-boot-starter:3.37.0")

testImplementation("com.redis:testcontainers-redis:2.2.2")
```

> `redisson-spring-boot-starter`는 Redisson과 Spring Boot auto-config를 연결. 버전은 2026-04 기준 최신 3.37.x 라인. Spring Boot 3.3 호환 여부 확인 후 실제 값 fix (redisson 릴리스 노트 참고).

- [ ] **Step 2: RedissonConfig 빈**

Create `src/main/java/com/ticketreservation/common/RedissonConfig.java`:

```java
package com.ticketreservation.common;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 단일 노드 Redis 클러스터용 Redisson 클라이언트.
 * 운영 환경에선 sentinel/cluster 모드로 분기 필요 — 현재는 Cycle 1 학습 목적 단일 노드.
 */
@Configuration
public class RedissonConfig {

    @Bean(destroyMethod = "shutdown")
    public RedissonClient redissonClient(
            @Value("${spring.data.redis.host:localhost}") String host,
            @Value("${spring.data.redis.port:6379}") int port
    ) {
        Config config = new Config();
        config.useSingleServer()
                .setAddress("redis://" + host + ":" + port);
        return Redisson.create(config);
    }
}
```

- [ ] **Step 3: application.yml**

Edit `src/main/resources/application.yml` — `spring:` 블록 안에 추가:

```yaml
  data:
    redis:
      host: localhost
      port: 6379
```

- [ ] **Step 4: IntegrationTestBase에 Redis Testcontainer 추가**

Edit `src/test/java/com/ticketreservation/support/IntegrationTestBase.java`:

```java
package com.ticketreservation.support;

import com.redis.testcontainers.RedisContainer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
public abstract class IntegrationTestBase {

    static final MySQLContainer<?> MYSQL = new MySQLContainer<>(
            DockerImageName.parse("mysql:8.0.39"))
            .withDatabaseName("ticket_reservation")
            .withUsername("app")
            .withPassword("app")
            .withReuse(true);

    static final RedisContainer REDIS = new RedisContainer(
            DockerImageName.parse("redis:7-alpine"))
            .withReuse(true);

    static {
        MYSQL.start();
        REDIS.start();
    }

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",      MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.data.redis.host",     REDIS::getHost);
        registry.add("spring.data.redis.port",     () -> REDIS.getMappedPort(6379));
    }
}
```

- [ ] **Step 5: 기존 테스트 전체 실행 (RedissonClient 추가로 컨텍스트 변화)**

```bash
./gradlew test
```

Expected: 모두 PASS. 컨텍스트 로드 시 Redis 연결 확인만 하고, 실제 락은 아직 호출되지 않으므로 성능 영향 미미.

- [ ] **Step 6: 커밋**

```bash
git add build.gradle.kts \
        src/main/resources/application.yml \
        src/main/java/com/ticketreservation/common/RedissonConfig.java \
        src/test/java/com/ticketreservation/support/IntegrationTestBase.java
git commit -m "chore(common): Redisson + Redis Testcontainer 의존 추가

- spring-boot-starter-data-redis + redisson-spring-boot-starter
- testcontainers-redis 공용 베이스 확장
- application.yml: spring.data.redis.{host,port}"
```

---

### Task 4.2: RedisDistributedLock + Service 분기

**Files:**
- Create: `src/main/java/com/ticketreservation/reservation/RedisDistributedLock.java`
- Modify: `src/main/java/com/ticketreservation/reservation/ReservationService.java`

- [ ] **Step 1: RedisDistributedLock wrapper**

Create `src/main/java/com/ticketreservation/reservation/RedisDistributedLock.java`:

```java
package com.ticketreservation.reservation;

import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Redisson {@link RLock} 기반 분산락 래퍼.
 * <p>
 * - waitTime: 락 획득 대기 상한.
 * - leaseTime: 락 보유 상한 (Lock 획득 후 자동 해제). 작업이 더 오래 걸리면 락이 먼저 풀려버린다.
 *   이 설계에선 leaseTime 을 충분히 길게(기본 10s) 두되, 운영 전환 시 재검토.
 */
@Component
public class RedisDistributedLock {

    private final RedissonClient redisson;

    public RedisDistributedLock(RedissonClient redisson) {
        this.redisson = redisson;
    }

    public <T> T withLock(String key, long waitMs, long leaseMs, Supplier<T> action) {
        RLock lock = redisson.getLock(key);
        boolean acquired = false;
        try {
            acquired = lock.tryLock(waitMs, leaseMs, TimeUnit.MILLISECONDS);
            if (!acquired) {
                throw new LockAcquisitionFailureException(
                        "분산락 획득 실패: key=" + key + ", waitMs=" + waitMs);
            }
            return action.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LockAcquisitionFailureException(
                    "분산락 대기 중 인터럽트: key=" + key, e);
        } finally {
            if (acquired && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    public static class LockAcquisitionFailureException extends RuntimeException {
        public LockAcquisitionFailureException(String msg) { super(msg); }
        public LockAcquisitionFailureException(String msg, Throwable t) { super(msg, t); }
    }
}
```

**설계 메모**:
- `withLock(key, waitMs, leaseMs, action)` 시그니처 — waitTime/leaseTime을 호출자가 결정. ReservationService가 도메인 의미에 맞는 값(예 wait=3000ms, lease=10000ms) 지정.
- `isHeldByCurrentThread()` 체크는 lease 자동 만료로 해제된 경우 `unlock()`이 IllegalMonitorStateException throw하는 걸 방지.

- [ ] **Step 2: ReservationService REDIS_DISTRIBUTED 분기**

Edit `ReservationService.java`:

```java
private static final long REDIS_LOCK_WAIT_MS = 3000L;
private static final long REDIS_LOCK_LEASE_MS = 10000L;

private final RedisDistributedLock redisLock;

// 생성자 파라미터에 RedisDistributedLock 추가
public ReservationService(
        TransactionalReservationExecutor executor,
        RedisDistributedLock redisLock,
        @Value("${reservation.lock-strategy:OPTIMISTIC}") LockStrategy lockStrategy
) {
    this.executor = executor;
    this.redisLock = redisLock;
    this.lockStrategy = lockStrategy;
}

Reservation reserveRedis(Long dropItemId, CreateReservationRequest request) {
    String key = "drop:" + dropItemId + ":reserve";
    return redisLock.withLock(
            key,
            REDIS_LOCK_WAIT_MS,
            REDIS_LOCK_LEASE_MS,
            () -> executor.reserveWithOptimisticLock(dropItemId, request)
    );
}
```

**설계 메모**:
- 락 안에서는 `reserveWithOptimisticLock` 을 호출 — 이미 작성된 메서드 재활용. Redis 락이 직렬화를 보장하므로 내부 `@Version` 충돌은 발생하지 않지만, DB 층의 safety net으로 남겨둔다.
- 키 포맷 `drop:{id}:reserve` — drop 단위 락. 다른 엔티티는 영향 없음.

- [ ] **Step 3: 빌드**

```bash
./gradlew compileJava
```

- [ ] **Step 4: 커밋**

```bash
git add src/main/java/com/ticketreservation/reservation/RedisDistributedLock.java \
        src/main/java/com/ticketreservation/reservation/ReservationService.java
git commit -m "feat(reservation): REDIS_DISTRIBUTED 전략 (Redisson RLock)

- RedisDistributedLock.withLock(key, waitMs, leaseMs, action) 래퍼
- ReservationService REDIS 분기: drop:{id}:reserve 키로 락 획득 후 DB 작업
- waitMs=3000, leaseMs=10000 (임시값, Chunk 5 측정 후 조정 가능)"
```

---

### Task 4.3: Redis Distributed Lock 동시성 테스트

**Files:**
- Create: `src/test/java/com/ticketreservation/reservation/ReservationRedisDistributedLockConcurrencyTest.java`

- [ ] **Step 1: 테스트 작성**

```java
package com.ticketreservation.reservation;

import com.ticketreservation.drop.DropItem;
import com.ticketreservation.drop.DropItemRepository;
import com.ticketreservation.drop.InsufficientStockException;
import com.ticketreservation.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Cycle 1 — REDIS_DISTRIBUTED 동시성 검증.
 */
@TestPropertySource(properties = "reservation.lock-strategy=REDIS_DISTRIBUTED")
class ReservationRedisDistributedLockConcurrencyTest extends IntegrationTestBase {

    @Autowired ReservationService reservationService;
    @Autowired DropItemRepository dropItemRepository;
    @Autowired ReservationRepository reservationRepository;

    DropItem item;

    private static final int TOTAL_STOCK = 50;
    private static final int THREADS = 100;
    private static final int QUANTITY_PER_REQUEST = 1;

    @BeforeEach
    void setUp() {
        reservationRepository.deleteAll();
        dropItemRepository.deleteAll();
        item = dropItemRepository.save(DropItem.create("한정판 REDIS", TOTAL_STOCK));
    }

    @Test
    @DisplayName("REDIS_DISTRIBUTED: 동시 100 요청, 재고 50 → 오버셀 없음 + 성공 = 50 + availableStock = 0")
    void redisDistributedLock_preventsOverSell() throws Exception {
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(THREADS);

        ExecutorService executor = Executors.newFixedThreadPool(THREADS);
        AtomicInteger success = new AtomicInteger();
        AtomicInteger insufficient = new AtomicInteger();
        AtomicInteger lockFailure = new AtomicInteger();
        AtomicInteger other = new AtomicInteger();

        for (int i = 0; i < THREADS; i++) {
            final int index = i;
            executor.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    reservationService.reserve(
                            item.getId(),
                            new CreateReservationRequest("user-" + index, QUANTITY_PER_REQUEST)
                    );
                    success.incrementAndGet();
                } catch (InsufficientStockException e) {
                    insufficient.incrementAndGet();
                } catch (RedisDistributedLock.LockAcquisitionFailureException e) {
                    lockFailure.incrementAndGet();
                } catch (Throwable t) {
                    other.incrementAndGet();
                } finally {
                    done.countDown();
                }
            });
        }

        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        assertThat(done.await(60, TimeUnit.SECONDS))
                .as("모든 스레드가 60초 안에 완료되어야 한다")
                .isTrue();
        executor.shutdownNow();

        DropItem reloaded = dropItemRepository.findById(item.getId()).orElseThrow();
        int reservationCount = reservationRepository.findAllByDropItemId(item.getId()).size();

        assertThat(success.get())
                .as("success=%d, insufficient=%d, lockFailure=%d, other=%d",
                        success.get(), insufficient.get(), lockFailure.get(), other.get())
                .isEqualTo(TOTAL_STOCK);
        assertThat(reloaded.getAvailableStock()).isEqualTo(0);
        assertThat(reservationCount).isEqualTo(TOTAL_STOCK);
        assertThat(insufficient.get() + lockFailure.get())
                .as("성공 외는 재고부족 또는 락 획득 실패만 기대. other=%d", other.get())
                .isEqualTo(THREADS - TOTAL_STOCK);
        assertThat(other.get()).isZero();
    }
}
```

- [ ] **Step 2: 실행**

```bash
./gradlew test --tests "com.ticketreservation.reservation.ReservationRedisDistributedLockConcurrencyTest"
```

Expected: PASS.

> **락 대기 타임아웃(waitMs=3000)**: 100 VU 동시 중 49개 대기 시, 락 보유 시간이 DB 트랜잭션 평균 20-50ms 라면 49 × 50 = 2.45s. 이론상 3000ms에 모두 성공 예상. 만약 `lockFailure > 0`가 관측되면 waitMs를 늘린다. (이 튜닝 자체가 Level 1 학습 포인트.)

- [ ] **Step 3: test-reviewer + 전체 테스트**

```bash
./gradlew test
```

- [ ] **Step 4: 커밋**

```bash
git add src/test/java/com/ticketreservation/reservation/ReservationRedisDistributedLockConcurrencyTest.java
git commit -m "test(reservation): REDIS_DISTRIBUTED 락 동시성 회귀 방지"
```

---

### Task 4.4: REDIS_DISTRIBUTED k6 재측정

**Files:**
- Create: `experiments/cycle-1/redis/k6.md`
- Create: `experiments/cycle-1/redis/k6-summary.json`
- Create: `experiments/cycle-1/redis/notes.md`

- [ ] **Step 1: 앱 기동 (REDIS_DISTRIBUTED 전략)**

```bash
docker compose up -d
RESERVATION_LOCK_STRATEGY=REDIS_DISTRIBUTED ./gradlew bootRun &
```

- [ ] **Step 2: seed + k6 실행 + DB 확인**

(기존과 동일 패턴)

- [ ] **Step 3: `experiments/cycle-1/redis/k6.md` 작성**

- [ ] **Step 4: `experiments/cycle-1/redis/notes.md` — Redisson 관찰**

- Redisson auto-release (leaseTime 만료 시 락 강제 해제)가 발생하는지.
- Redis memory 증가 여부 (`docker exec tr-redis redis-cli info memory`).
- `redis-cli MONITOR` 로 실제 명령 관찰 (`SET drop:1:reserve ... NX PX 10000`, `DEL drop:1:reserve` 패턴).

- [ ] **Step 5: 앱 종료, 커밋**

```bash
pkill -f 'bootRun' || true
docker compose down

git add experiments/cycle-1/redis/
git commit -m "docs(experiments): cycle-1 REDIS_DISTRIBUTED k6 측정 + Redisson 관찰"
```

---

### Chunk 4 완료 기준

- [ ] REDIS_DISTRIBUTED 분기 구현 + 테스트 PASS.
- [ ] `experiments/cycle-1/redis/{k6.md, notes.md}` 작성.
- [ ] Level 1 정량 목표 대비 달성/미달성 명시.

---

## Chunk 5: 비교 매트릭스 + 블로그 + CLAUDE.md & README 업데이트 + PR

> **Chunk 목적**: 3종 락의 측정치를 한 페이지에 모으고, 블로그 1편으로 정리한 뒤 PR을 올려 Cycle 1을 종료한다.

### Task 5.1: 비교 매트릭스 작성

**Files:**
- Create: `experiments/cycle-1/comparison.md`

- [ ] **Step 1: 매트릭스 작성**

```markdown
# Cycle 1 — 락 3종 비교 매트릭스

## 시나리오
- DROP total_stock=100 (k6), 50 (Java 통합 테스트)
- VUS=100, 동시 1회
- 환경: 로컬 Docker Compose (MySQL 8.0.39, Redis 7), HikariCP max={값}
- 측정일: 2026-04-22

## 수치 (Before/After)

| 지표 | baseline (no-lock) | OPTIMISTIC | PESSIMISTIC | REDIS_DISTRIBUTED |
|------|-------------------:|----------:|------------:|-------------------:|
| p50 (ms)           |  |  |  |  |
| p95 (ms)           |  |  |  |  |
| p99 (ms)           |  |  |  |  |
| max (ms)           |  |  |  |  |
| TPS (req/s)        |  |  |  |  |
| 2xx rate           |  |  |  |  |
| 4xx rate           |  |  |  |  |
| **오버셀 건수**    | Y (baseline에 명시) | 0 | 0 | 0 |
| DB 최종 available_stock | (모순값) | 0 | 0 | 0 |

## 재시도/락 실패 관측

| 지표 | OPTIMISTIC | PESSIMISTIC | REDIS_DISTRIBUTED |
|------|-----------|-------------|--------------------|
| 재시도 발생 건수   |  | N/A | N/A |
| 락 타임아웃 건수   | N/A |  | N/A |
| 락 획득 실패 건수  | N/A | N/A |  |

## 코드 복잡도 (정성)

| 항목 | OPTIMISTIC | PESSIMISTIC | REDIS_DISTRIBUTED |
|------|-----------|-------------|--------------------|
| 추가 파일 수        | `@Version` 필드, 재시도 루프 | `findByIdForUpdate` 1개 | `RedisDistributedLock` + `RedissonConfig` |
| 인프라 의존         | 없음 | 없음 | Redis (+Redisson) |
| 실패 모드 복잡도    | 재시도 소진 | 락 타임아웃/deadlock | 락 획득 실패/leaseTime 만료 |
| 분산 환경 대응      | 엔티티 기반 → 단일 DB에만 유효 | 단일 DB에만 유효 | 다중 인스턴스에서 유효 |

## 해석

- `{OPTIMISTIC 요약}` — 낮은 contention 시 간단·빠르고, 높은 contention 시 재시도 비용.
- `{PESSIMISTIC 요약}` — 정합성 확실, DB 커넥션 풀이 병목.
- `{REDIS_DISTRIBUTED 요약}` — 스케일아웃 시 선택지, DB 부담 경감.

## 권장 (본 프로젝트 기준)

- 본 프로젝트는 단일 앱 인스턴스이므로 Cycle 1 종료 시 `application.yml` 기본값을 `{선택}` 으로 둔다.
- 향후 Cycle 3에서 인스턴스 스케일아웃 시점에 `REDIS_DISTRIBUTED`로 재전환 고려.

## Level 1 목표 달성 여부

| 목표 | 달성 |
|------|-----|
| 3종 락 모두 오버셀 0 | ✅ |
| OPTIMISTIC p99 ≤ {목표값} | ✅/❌ |
| PESSIMISTIC p99 ≤ {목표값} | ✅/❌ |
| REDIS_DISTRIBUTED p99 ≤ {목표값} | ✅/❌ |
| 실패 모드 문서화 | ✅ |
```

- [ ] **Step 2: 커밋**

```bash
git add experiments/cycle-1/comparison.md
git commit -m "docs(experiments): cycle-1 비교 매트릭스 (OPTIMISTIC/PESSIMISTIC/REDIS)"
```

---

### Task 5.2: 블로그 초안

**Files:**
- Create: `docs/blog/2026-04-22-cycle-1-concurrency.md`

- [ ] **Step 1: 블로그 작성 (구조 템플릿 준수)**

```markdown
# Cycle 1 — 동시성: 오버셀을 락 3종으로 막아본 기록

> 시리즈 목차: `{링크}`
> 저장소: `{github url}` · 브랜치 PR: `{pr url}`

## 1. 문제 재현 — baseline

Cycle 0에서 의도적으로 남겨둔 오버셀. 재현 수치:

- 시나리오: 재고 50, 동시 100명 각 1개 예약
- 결과(5회 평균): success=X, availableStock=Y (0 미만 빈도 Z/5)

(`experiments/cycle-1/baseline/oversell-java-runs.md` 표 삽입)

k6 TPS/p99:

(`experiments/cycle-1/baseline/k6-no-lock.md` 요약 삽입)

## 2. 가설

- JPA `@Version` 으로 충돌 감지 + 재시도로 수렴시킬 수 있다.
- `SELECT FOR UPDATE` 로 직렬화하면 충돌 자체가 사라지지만 DB 병목 가능.
- Redis 분산락은 스케일아웃 대비 옵션으로 유효하지만 운영 복잡도가 증가한다.

## 3. 수정

(각 락 구현 코드 스니펫 + 설명)

### 3.1 OPTIMISTIC — `@Version` + 재시도 루프
### 3.2 PESSIMISTIC — `SELECT FOR UPDATE`
### 3.3 REDIS_DISTRIBUTED — Redisson `RLock`

## 4. 재측정 (Before/After)

(`experiments/cycle-1/comparison.md` 표 삽입)

## 5. 남은 한계 + 다음 사이클 예고

- (선택한 기본 전략)의 한계 및 운영 시 주의.
- Cycle 2 (쿼리/인덱스, HikariCP 튜닝)에서 연결 풀 압박을 본격적으로 풀어본다.

## 부록 — AI 하네스 회고

- Claude가 도운 부분: 플랜 문서, 재시도 로직 설계, 비교 매트릭스 포맷.
- 내가 손본 부분: 락 전략 enum 네이밍, Redisson leaseTime 기본값, 문서의 "해석" 문단.
```

- [ ] **Step 2: 커밋**

```bash
git add docs/blog/2026-04-22-cycle-1-concurrency.md
git commit -m "docs(blog): Cycle 1 회고 초안 (락 3종 비교)"
```

---

### Task 5.3: CLAUDE.md & README 업데이트

**Files:**
- Modify: `CLAUDE.md`
- Modify: `README.md`

- [ ] **Step 1: CLAUDE.md — 현재 상태 + Cycle 2 진입점**

"현재 상태" 섹션을 Cycle 1 완료로 갱신, 주요 산출물 목록, 다음 사이클(2 — 쿼리/인덱스) 진입점 기록.

- [ ] **Step 2: README.md — 사이클 목차 + 주요 수치**

```markdown
| # | 주제 | 상태 |
|---|------|------|
| 0 | MVP + 오버셀 재현 | ✅ |
| 1 | 동시성 (@Version / SELECT FOR UPDATE / Redisson) | ✅ |
| 2 | 쿼리/인덱스 + HikariCP | 예정 |
...
```

주요 수치 섹션에 오버셀 0건·p99 before/after 한 줄씩.

- [ ] **Step 3: 플랜 체크박스 모두 완료 표시**

이 문서의 모든 `- [ ]` → `- [x]`.

- [ ] **Step 4: 커밋**

```bash
git add CLAUDE.md README.md docs/plans/2026-04-22-cycle-1-concurrency.md
git commit -m "docs: Cycle 1 완료 반영 + Cycle 2 진입점 기록"
```

---

### Task 5.4: 원격 푸시 + PR 생성

- [ ] **Step 1: 원격 브랜치 푸시**

```bash
git push -u origin cycle-1-concurrency
```

- [ ] **Step 2: PR 생성 (gh CLI, 배포 영향 체크리스트 포함)**

```bash
gh pr create --base main --title "Cycle 1 — 동시성: 오버셀 방지를 위한 락 3종 구현 + 비교" --body "$(cat <<'EOF'
## Summary

- JPA `@Version`(OPTIMISTIC) / `SELECT FOR UPDATE`(PESSIMISTIC) / Redisson `RLock`(REDIS_DISTRIBUTED) 3종 구현
- 동일 k6 시나리오(VUS=100)에서 TPS/p99/오버셀 Before/After 측정
- `reservation.lock-strategy` 설정으로 런타임 전환 가능, 기본값 `{선택값}`
- 블로그 초안: `docs/blog/2026-04-22-cycle-1-concurrency.md`

## Before / After 수치 (요약)

| 지표 | baseline | OPTIMISTIC | PESSIMISTIC | REDIS |
|------|---------:|----------:|-----------:|------:|
| p99 (ms) |  |  |  |  |
| TPS      |  |  |  |  |
| 오버셀   | 발생 | 0 | 0 | 0 |

자세한 수치는 `experiments/cycle-1/comparison.md` 참조.

## 주요 의사결정

- `LockStrategy` enum + 런타임 설정: 비교/학습 목적을 위해 전략 단일 코드 경로 유지.
- `TransactionalReservationExecutor` 분리: Redis 락 · 재시도 루프에서 `@Transactional` self-invocation 우회.
- Chunk 2에서 Cycle 0의 `ReservationConcurrencyTest`(오버셀 재현) 삭제 — `@Version` 도입 후 재현 불가. baseline 수치는 `experiments/`에 보존.

## 배포 영향 체크리스트 ⚠️

- [x] **환경변수 추가**: `RESERVATION_LOCK_STRATEGY` (또는 `reservation.lock-strategy` in application.yml). 미설정 시 default `OPTIMISTIC`.
- [x] **DB 스키마**: `drop_item.version` (long) 컬럼 추가. `ddl-auto=update` 가 자동 반영하지만 운영 DB에 대해서는 명시적 마이그레이션(Cycle 2에서 Flyway 도입 예정) 전까진 수동 ALTER 필요.
- [x] **신규 인프라 의존**: Redis 7 (기존 docker-compose에 이미 존재). REDIS_DISTRIBUTED 전략 사용 시 필수.
- [x] **의존 추가**: `spring-boot-starter-data-redis`, `redisson-spring-boot-starter:{ver}`, `testcontainers-redis:{ver}`.
- [x] **로그 변화**: OPTIMISTIC 재시도 시 Hibernate가 `ObjectOptimisticLockingFailureException` 을 던지는데, 정상 경로이므로 ERROR로 수집되지 않도록 로깅 정책 확인.

## Test plan

- [ ] `./gradlew test` 전 케이스 PASS (총 `{건수}`)
- [ ] test-reviewer 서브에이전트 리뷰에서 CRITICAL 0
- [ ] `docker compose up -d` + `./gradlew bootRun` + `k6 run scripts/k6/reserve.js` 3 전략 수동 재현 가능
- [ ] CI 그린

## 후속

- Level 1 목표 달성 여부: `experiments/cycle-1/comparison.md` 매트릭스 참조.
- 다음 사이클(Cycle 2 — 쿼리/인덱스 + HikariCP) 진입 전 baseline 측정 루틴 반복.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
EOF
)"
```

- [ ] **Step 3: CI 그린 확인**

```bash
gh pr checks --watch
```

- [ ] **Step 4: 사용자와 리뷰 후 머지**

머지는 사용자 승인 후 본인이 수동으로 (전역 룰: "main 브랜치는 PR 머지로만 배포"). `gh pr merge` 자동 실행 금지.

---

### Chunk 5 완료 기준 (= Cycle 1 전체 종료)

- [ ] 비교 매트릭스 + 블로그 초안 + CLAUDE.md/README 업데이트 완료.
- [ ] PR 생성, CI 그린, 배포 영향 체크리스트 포함.
- [ ] Level 1 정량 목표 달성 판정 (comparison.md 하단 표).
- [ ] 사용자 승인 후 머지 → 다음 Cycle 2 진입.

---

## 롤백/중단 시나리오

- **Chunk 2에서 @Version 도입 후 기존 테스트 회귀**: git revert로 Chunk 2 커밋 되돌림. baseline 수치는 이미 별도 커밋으로 보존되어 있음.
- **Redis Testcontainer가 느려 CI에서 타임아웃**: `RedisContainer` `.withReuse(true)` + `~/.testcontainers.properties`에 `testcontainers.reuse.enable=true` 설정. CI는 런마다 컨테이너 재생성 (reuse 불가)이므로 timeout을 30분으로 확장하거나 Redis 테스트만 태그로 분리 고려.
- **k6 수치가 local 환경별로 편차가 큼**: baseline/each-strategy 모두 **동일 세션 내**에서 순차 측정해 상대값(baseline 대비 X배)을 주장. 절대 수치 비교는 참고용.

---

## 다음 사이클 예고 — Cycle 2 (쿼리/인덱스 + HikariCP)

- 시드 확장 (drop_item 10만~100만 row, 실제 검색/필터 쿼리 유도).
- slow query log 켜고 인덱스 설계 Before/After.
- HikariCP 풀 크기·timeout 튜닝 + Prometheus 연동(Actuator).
- Cycle 1에서 노출된 "커넥션 풀 병목" 가설을 숫자로 검증 (예: PESSIMISTIC TPS 상한이 pool 크기에 비례하는가).