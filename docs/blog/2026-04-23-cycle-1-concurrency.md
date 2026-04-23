# Cycle 1 — 동시성: 락 3종을 비교하려다 "도구 선택 기준" 을 배운 기록

> 시리즈 이전 글: [Cycle 0 — MVP와 오버셀 재현](./2026-04-22-cycle-0-mvp.md)

한정판 드롭 · 티켓 예매 도메인 기반 튜닝 연습 사이드 프로젝트. 이번 사이클의 주제는 **동시성 제어**. 원래 계획은 "JPA 낙관적 락 / 비관적 락 / Redis 분산락 3종 비교" 였지만, 구현하면서 **2종을 배제** 하게 됐다. 배제 과정 자체가 이번 사이클의 핵심 학습이었다.

## 1. 문제 재현 — baseline

Cycle 0 에서 의도적으로 남겨둔 오버셀을 수치화. 조건:

- `drop_item` 재고 100, 동시 VU 100명, 각 1개씩 예약 요청
- 앱은 단순한 `findById → decreaseStock → save` 패턴 (락 없음)
- 부하 도구로 HTTP POST 100개 동시 발사

측정 환경은 AWS 소형 인스턴스 근사치:

- DB: MySQL 8.0.39 (docker, `cpus=2, mem_limit=1g`) — RDS db.t4g.micro 스펙
- 앱: OpenJDK 21.0.2 (JVM heap 512MB 고정, CPU 힌트 2) — EC2 t4g.micro 근사

호스트가 너무 크면 "여유로운 수치" 가 나와 락 전략 차이가 묻히기 때문에 일부러 좁혔다.

결과:

```
p99 = 541ms,  TPS = 182 req/s,  failure rate = 0%
DB 최종: available_stock = 89, reservation = 100
```

100 요청이 **전부 201 응답을 받았지만**, DB 에선 재고가 **89만 남아 있고** 예약 레코드는 **100개**. 11번만 decrement 가 "이기고" 나머지 89번은 lost update 로 사라진 것. **89건 오버셀**.

왜 11번만 이겼나: HikariCP 기본 pool = 10. 앱이 동시에 여는 DB 연결이 10개. 100 VU 가 쏟아져도 DB 는 10개씩 배치로 처리. 한 배치의 10개 트랜잭션이 같은 스냅샷을 읽고 모두 같은 값으로 UPDATE → 1 effective decrement 만 반영 → 약 10~11 배치가 이긴 결과.

Cycle 1 의 출발점.

## 2. 원 계획 vs 실제

계획은 3종 락을 구현 · 측정 · 비교 매트릭스로 정리하는 것. 실제로는:

| 전략 | 계획 | 실제 |
|------|------|------|
| 낙관적 락 (@Version + 재시도) | 구현·비교 | **구현 → 검증 → 배제** |
| 비관적 락 (SELECT FOR UPDATE) | 구현·비교 | ✅ 구현·비교 |
| Redis 분산락 (Redisson RLock) | 구현·비교 | **설계 검토 → 배제** |
| 조건부 원자 UPDATE (계획 외) | — | ✅ 추가 구현·비교 |

**"3종 비교" 프레임을 밀고 가는 것보다 "도구 적합성" 을 기록하는 게 사이클의 진짜 가치** 라고 판단했다.

## 3. 설계 판단 — 낙관적 락 배제

낙관적 락의 전제는 **"경합이 드물 것"**. 충돌 시 재시도로 해결하는 구조다. 충돌이 흔하면 재시도 비용이 쌓여서 역효과.

우리 유스케이스는 **hot row + high contention** — 재고 50 에 100 VU 동시 접근, 경합률 200%. 전제가 정반대.

실제로 구현해봤다. JPA `@Version` 필드 + 최대 5회 재시도 + 고정 backoff `[0, 10, 25, 50, 100]ms`. 구현 자체는 깔끔히 돌아갔다. 하지만 회귀 테스트를 저사양 환경에서 돌리면 **일부 스레드가 5회 모두 UPDATE 경쟁에서 실패** 로 소진돼 500 응답 반환 → 테스트가 간헐적으로 깨지는 flaky.

"재시도 수를 늘려 우회하자" 도 한 가지 방법이지만, 본질은 **낙관적 락이 hot row 에 안 맞는 도구** 라는 것. 낙관적 락은 **저경합** 유스케이스(사용자 프로필 수정, 문서 편집, 주문 상태 전이 등) 에서 진짜 강한 도구다.

→ 배제. git log 에 시도의 궤적이 남는다 — "구현 → 학습 → 되돌림". 이 궤적 자체가 블로그 · 포트폴리오 자산이라고 봤다.

## 4. 설계 판단 — Redis 분산락 배제

Redis 분산락의 일반 용도:

- 다중 DB / sharded DB (단일 row 에 락 걸 곳이 없음)
- DB 외 자원 조율 (cron 리더 선출, 외부 API 레이트 제한)
- 여러 서비스가 같은 자원 다루는 서비스 메시 시나리오

우리 상황: **단일 DB · 단일 서비스**. 이 경우 비관적 락(`SELECT FOR UPDATE`) 이 이미 완결된 해법이다. 모든 앱 인스턴스가 같은 DB 에 접근하므로 DB 행락이 **인스턴스 간 직렬화까지 자동 보장**.

그럼 Redis 분산락 추가로 얻는 이점은? 이론상:
- 락 대기를 Redis 층에서 흡수 → DB 커넥션 풀 효율 ↑
- 하지만 단일 인스턴스 + 100 VU 규모에선 차이 미세

반면 잃는 것:

- **split-brain 위험**: Redis 락은 lease 기반. GC pause 나 네트워크 지연으로 lease 만료 전에 작업이 끝나지 않으면 두 스레드가 동시에 크리티컬 섹션에 진입 → lost update. watchdog 로 완화 가능하지만 근본 제거는 안 됨.
- **2중 방어 (Redis + 행락)** 는 redundant: DB 행락이 이미 직렬화 보장하는데 Redis 층 추가로 얻는 안전성 이득이 0. Redis 의 성능 이점(DB 부담 경감) 도 행락과 겹치면 상쇄됨.

이 프로젝트 맥락에서 Redis 분산락은 **"맞지 않는 도구"**. 다중 DB / 다중 서비스 / 외부 자원 조율 상황이 오면 재평가.

→ 배제.

## 5. 구현한 2종 — 비관적 락 · 조건부 원자 UPDATE

### 5.1 비관적 락 — `SELECT ... FOR UPDATE`

JPA 관용 패턴:

```java
@Lock(LockModeType.PESSIMISTIC_WRITE)
@QueryHints({@QueryHint(name = "jakarta.persistence.lock.timeout", value = "3000")})
@Query("SELECT d FROM DropItem d WHERE d.id = :id")
Optional<DropItem> findByIdForUpdate(@Param("id") Long id);
```

```java
@Transactional
public Reservation reserve(Long dropItemId, CreateReservationRequest req) {
    DropItem item = dropItemRepository.findByIdForUpdate(dropItemId)
            .orElseThrow(() -> new DropNotFoundException(dropItemId));
    item.decreaseStock(req.quantity());
    return reservationRepository.save(Reservation.create(dropItemId, req.userId(), req.quantity()));
}
```

- InnoDB 가 row 에 X lock 을 걸고 트랜잭션 커밋까지 유지
- 동시 요청은 락 해제까지 대기 (최대 3초 — fail-fast)
- 엔티티 rich model 유지: `DropItem.decreaseStock()` 도메인 메서드 그대로 사용

`lock.timeout=3000ms` 의 의미는 **"다른 트랜잭션이 쥔 락이 풀리길 최대 3초 기다림"**. 락 보유 시간이 아니라 획득 대기 시간. 길게 잡으면 HikariCP pool 고갈 · HTTP timeout · 큐 폭발 위험. 3초는 실무 heuristic 기반 초안 — 측정 후 조정 가능.

### 5.2 조건부 원자 UPDATE

한 SQL 문에 **"조건 + 감산"** 을 원자로 묶음. SELECT 없음, 앱 레벨 락 코드 없음.

```java
@Modifying
@Query("UPDATE DropItem d SET d.availableStock = d.availableStock - :quantity " +
       "WHERE d.id = :id AND d.availableStock >= :quantity")
int decreaseStockIfEnough(@Param("id") Long id, @Param("quantity") int quantity);
```

```java
private Reservation reserveAtomic(Long dropItemId, CreateReservationRequest req) {
    int affected = dropItemRepository.decreaseStockIfEnough(dropItemId, req.quantity());
    if (affected == 0) {
        dropItemRepository.findById(dropItemId)
                .orElseThrow(() -> new DropNotFoundException(dropItemId));
        throw new InsufficientStockException("재고 부족: dropItemId=" + dropItemId);
    }
    return reservationRepository.save(Reservation.create(...));
}
```

동작 원리:

- `WHERE available_stock >= :quantity` 조건절이 음수 재고를 원천 차단
- 여러 요청이 동시에 UPDATE 쏴도 InnoDB 가 UPDATE 실행 시 **row lock 을 찰나만 자동으로** 잡아 직렬화 → 순차 처리
- 영향받은 row 수 (0/1) 로 성공·실패 분기
  - 0 → 재고 부족 또는 드롭 없음 (`findById` 로 구분)
  - 1 → 성공

병렬 프로그래밍의 **CAS (Compare-And-Swap)** 와 같은 계보. "예상 조건 만족하면 바꿈, 아니면 조용히 실패" 의 DB 버전.

## 6. 재측정 — Before/After

같은 환경 · 같은 시나리오:

| 지표 | baseline | 비관적 락 | 조건부 원자 UPDATE |
|---|---:|---:|---:|
| p99 | 541 ms | 759 ms | 588 ms |
| TPS | 182 | 130 | 168 |
| 오버셀 | **89** | **0** | **0** |
| DB 정합성 | ❌ | ✅ | ✅ |

**3가지 해석**:

### 해석 1. 비관적 락은 "올바른 답을 느리게"

DB 왕복 4회 (SELECT FOR UPDATE + UPDATE + INSERT + COMMIT). 락 대기로 직렬화. baseline 대비 **TPS -29%, p99 +40%**. 정합성 대가.

### 해석 2. 조건부 원자 UPDATE 는 "올바른 답을 빠르게"

DB 왕복 3회 (UPDATE + INSERT + COMMIT). 락은 InnoDB 내부에서 찰나만.

- 비관적 락 대비: **p99 -23%, TPS +30%**
- baseline 대비: **p99 +9%, TPS -8%** (거의 동등)

정합성과 속도를 동시에 확보. **단일 값 감산 같은 단순 케이스** 에 한함.

### 해석 3. baseline 은 "잘못된 답을 빠르게"

빠른 이유 = 락 대기 0 + lost update 로 덮어쓰고 끝. 정합성 0%. "빠르지만 망가짐".

숫자만 보면 조건부 원자 UPDATE 압승. 하지만 다음 섹션에서 왜 default 를 비관적 락으로 뒀는지 설명한다.

## 7. 최종 선택 — default 는 비관적 락

이 프로젝트의 락 전략 default 는 비관적 락으로 뒀다. "조건부 원자 UPDATE 가 빠른데 왜?" 에 대한 답.

### 조건부 원자 UPDATE 의 한계 — 도메인 확장성

이 패턴은 **"값 하나를 조건부로 감산"** 에만 맞는다. 다음이 더해지면 깨진다:

- **상태 전이** (PENDING → CONFIRMED → CANCELED 같은 여러 단계)
- **여러 필드 동시 변경** (재고 + 마지막 예약 시각 + 통계 카운터 등)
- **도메인 이벤트 발행** (outbox 패턴)
- **JPA 엔티티 라이프사이클 훅** (`@PreUpdate`, `@PostPersist`, auditing)

이 프로젝트 다음 사이클 (Cycle 3) 주제가 **결제 · Outbox · 멱등성**. 여기서 예약 생성은:

1. 재고 차감
2. 상태 = PENDING
3. `Payment` 엔티티 생성
4. Outbox 이벤트 발행

이 **한 트랜잭션** 에 담긴다. 조건부 원자 UPDATE 로는 여러 엔티티 · 여러 필드 를 한 SQL 에 담을 수 없다.

### 비관적 락이 확장성 유리

비관적 락은 `@Transactional` + 엔티티 rich model 로 자연스럽게 확장된다:

```java
@Transactional
public void reserveAndPay(...) {
    DropItem item = dropItemRepository.findByIdForUpdate(id);
    item.decreaseStock(qty);                          // 1. 재고
    Reservation r = Reservation.create(...);
    reservationRepository.save(r);                    // 2. 상태 PENDING
    Payment p = Payment.create(r);
    paymentRepository.save(p);                        // 3. Payment
    outbox.publish(ReservationCreatedEvent.of(r));   // 4. Outbox
}
```

락 하나로 전체 직렬화 + 엔티티 모델 유지.

### 판단 기준

**"지금 조금 느리더라도 미래 확장에 맞는 구조"**. 로드맵이 Cycle 3 에서 다중 엔티티 · 상태 전이 · 이벤트 발행으로 확장되는 걸 알고 있기에, 조건부 원자 UPDATE 로 갔다가 다시 비관적 락으로 돌아가는 왕복을 피했다.

**단일 유스케이스 "재고 차감만" 서비스라면 조건부 원자 UPDATE 가 정답**. 이건 정직하게 블로그에 남긴다. 도구 선택은 **현재 요구** 가 아니라 **곧 오는 요구** 까지 보고 해야 한다는 것이 이 사이클의 핵심 학습이다.

## 8. 남은 한계

- **HikariCP pool = 10** 이 측정치의 상한을 규정. pool 을 20 으로 올리면 비관적 락 TPS 가 실제로 얼마나 오르나? DB 가 먼저 병목이 오나? → **Cycle 2 핵심 실험**
- **InnoDB 격리 수준** 을 REPEATABLE_READ → READ_COMMITTED 로 낮추면 gap lock 이 사라짐. 단일 row 시나리오엔 영향 작지만 범위 조회 시 유의미 → Cycle 2
- **조건부 원자 UPDATE 를 다중 인스턴스 · 수천 VU 규모** 에서 측정하면? 본 측정은 단일 인스턴스 100 VU → Cycle 6 (Capacity Planning) 에서 재현

## AI 하네스 회고 — AI 가 도운 부분 vs 내가 판단한 부분

이 프로젝트는 Claude Code 와 짝으로 작업 중이다. 사이클마다 **"AI 가 도운 부분 vs 내가 판단한 부분"** 을 1 페이지로 남긴다.

**AI 가 도운 부분**

- 각 락 전략의 구조적 차이 설명 (DB 왕복 수, 락 보유 시간, tx 길이 등)
- TDD 흐름 (Red → Green) 코드 스캐폴딩
- AWS 소형 근사 리소스 제한 (docker cpus/mem, JVM flags) 구성 제안
- 서브에이전트 리뷰로 flaky 위험 탐지 (HikariCP pool 이 병목이 될 가능성 등)
- k6 시나리오 초안, 측정 md 템플릿

**내가 판단한 부분 (AI 제안을 거부하거나 수정)**

- **"3종 비교" 프레임 포기** — 낙관적 락 · Redis 분산락 둘 다 "도구 적합성" 관점에서 배제. AI 는 원 계획을 성실히 따르는 쪽이었지만, "이 프레임이 이 프로젝트에 맞지 않는다" 는 판단은 내가 했다.
- **호스트 그대로 측정 → AWS 소형 근사로 축소** — AI 초안은 호스트 그대로였지만, 그러면 수치가 "여유롭게" 나와 비교 의미가 약함. 제약 환경 적용을 내가 주장.
- **default 를 비관적 락으로 결정** — 조건부 원자 UPDATE 가 수치상 우월하지만, Cycle 3 확장성을 보고 비관적 락 유지. 현재 수치가 아니라 로드맵을 보고 판단.
- **GC 세부 플래그 연기** — AI 가 "방어적으로" 붙이려던 `AlwaysPreTouch` · `HeapDumpOnOutOfMemoryError` · `MaxMetaspaceSize` 같은 것들을 Cycle 5 (GC/OOM) 주제로 연기.
- **2중 방어 (Redis + 행락) 제안 거절** — 내가 "그럼 Redis 가 redundant 아닌가" 라고 짚은 뒤 AI 가 동의해 배제 쪽으로 전환.

**얻은 인사이트**

AI 는 원 계획을 성실히 구현해준다. 하지만 **"이 계획 조항 자체가 이 유스케이스에 맞나?"** 를 재검토하는 역할은 사람이 맡아야 한다. "AI 의 제안을 무조건 받거나 의심하는" 이분법이 아니라, **"현재 설계 결정이 로드맵 전체와 일관되는가?"** 라는 구체 질문으로 필터링하는 흐름이 이번 사이클에도 계속 유효했다.

또 하나: **시도해서 배제한 것이 처음부터 안 하는 것보다 강력하다**. 낙관적 락은 실제로 구현해보고 flaky 까지 관측한 뒤 배제했고, Redis 는 설계 검토 단계에서 "왜 맞지 않는지" 를 구체화한 뒤 배제했다. 둘 다 커밋 로그와 플랜 문서에 궤적이 남고, 그게 블로그의 설득력이 된다.

## 다음 예고 — Cycle 2 (쿼리/인덱스 + HikariCP)

- 대량 시드(수십만 row, 현실적 80/20 분포) 로 slow query 유발
- 인덱스 설계로 베이스라인 튜닝
- HikariCP 파라미터 튜닝 (max pool, timeouts, leak detection)
- 이번 사이클에서 얻은 락 수치가 풀 크기에 따라 어떻게 변하는지 관찰

---

*Repo: [ticket-reservation](https://github.com/xxx-sj/ticket-reservation) · Spec: [docs/specs/](https://github.com/xxx-sj/ticket-reservation/tree/main/docs/specs) · Plan: [docs/plans/](https://github.com/xxx-sj/ticket-reservation/tree/main/docs/plans) · Experiments: [experiments/cycle-1/](https://github.com/xxx-sj/ticket-reservation/tree/main/experiments/cycle-1)*