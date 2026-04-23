# CLAUDE.md

이 파일은 Claude Code가 프로젝트 오픈 시 자동 로드한다. 새 세션도 아래만 읽으면 즉시 복구 가능해야 한다.

---

## 프로젝트

**ticket-reservation** — 한정판 드롭/티켓 예매 도메인을 Java/Spring/JPA 스택으로 구현하고, "측정 → 가설 → 수정 → 재측정" 튜닝 사이클을 반복하는 학습·포트폴리오 프로젝트.

## 항상 먼저 읽을 문서 (순서대로)

1. [docs/specs/2026-04-19-mvp-design.md](docs/specs/2026-04-19-mvp-design.md) — 도메인/사이클 로드맵/기술 스택 근거
2. [docs/plans/2026-04-19-mvp.md](docs/plans/2026-04-19-mvp.md) — MVP 단계별 체크리스트 (진행 상태는 `- [ ]`로 추적)

## 현재 상태

- **Cycle 0 (MVP) 완료** + **Cycle 1 (동시성) 완료** — `cycle-1-concurrency` 브랜치, PR 준비
- Cycle 0 산출물:
  - `POST /api/drops/{dropId}/reservations` 동작 (201 + Location + JSON body)
  - 공통 에러 응답 `{status, code, message, errors?}` + `ErrorCode` enum + `BusinessException`
  - `BaseTimeEntity` (JPA Auditing)
- Cycle 1 산출물:
  - `LockStrategy` enum — `PESSIMISTIC` (default) + `ATOMIC_CONDITIONAL_UPDATE`
  - `DropItemRepository.findByIdForUpdate` (비관적 락) + `decreaseStockIfEnough` (조건부 원자 UPDATE)
  - 동시성 회귀 테스트 2종 (`ReservationPessimisticLockConcurrencyTest`, `ReservationAtomicUpdateConcurrencyTest`)
  - 실측 환경: docker MySQL `cpus=2, mem_limit=1g` + bootRun JVM `-Xms512m -Xmx512m -XX:ActiveProcessorCount=2` (AWS t4g.micro 근사)
  - `experiments/cycle-1/` — baseline / pessimistic / atomic k6 측정 + comparison.md
  - `docs/blog/2026-04-23-cycle-1-concurrency.md` 블로그 초안
  - 배제된 전략 2종 (낙관적 락 — Chunk 2, Redis 분산락 — Chunk 4) 배제 근거 플랜 문서에 기록
- **Cycle 1 최종 수치** (100 VU × 1 iter, 재고 100):
  | | baseline | PESSIMISTIC | ATOMIC |
  |---|---:|---:|---:|
  | p99 | 541ms | 759ms | 588ms |
  | TPS | 182 | 130 | 168 |
  | 오버셀 | 89 | 0 | 0 |
- **다음: Cycle 2 (쿼리/인덱스 + HikariCP)** — PR 머지 후 브랜치 생성

## Cycle 2 진입 시작점

1. Cycle 1 PR 머지 후 `git checkout main && git pull`
2. `git checkout -b cycle-2-query-index`
3. `docs/plans/YYYY-MM-DD-cycle-2-query-index.md` 작성 (writing-plans 스킬)
   - 대량 시드 (수십만 row, 현실적 80/20 분포)
   - slow query 유발 → 인덱스 설계 → HikariCP 튜닝
4. baseline 측정:
   - 주요 조회/쿼리 EXPLAIN
   - HikariCP 기본값 (pool=10, connectionTimeout 등) 수치 기록
5. 측정값 기반 **Level 1 목표** 정의 (선확정 금지)
6. 블로그: `docs/blog/YYYY-MM-DD-cycle-2-query-index.md`

**Cycle 1 에서 파생된 열린 질문 (Cycle 2 에서 검증)**:
- HikariCP `maximum-pool-size` 10 → 20 올리면 PESSIMISTIC TPS 얼마나 오르나? DB 쪽 병목이 먼저 오나?
- InnoDB `innodb_buffer_pool_size` 튜닝 영향?
- 격리 수준 REPEATABLE_READ → READ_COMMITTED 변경 시 gap lock 영향? (단일 row 엔 작지만 범위 조회 시 유의미)

## 진행 이어가기 (Resume Protocol)

새 세션이 아래 순서로 작업을 이어간다:

1. 위 두 문서 읽기
2. `docs/plans/2026-04-19-mvp.md` 에서 **미체크 `- [ ]` 스텝**부터 재개
3. 사이클(1~6) 진입 시엔 **baseline 측정 먼저**. Level 1 숫자 목표는 측정값 기반으로 그때 정의 (선확정 금지)
4. 사이클 종료 시 블로그 1편 작성 + `docs/blog/` 에 초안 저장

## 작업 원칙 (프로젝트 고유)

1. **Right-sized 엔지니어링** — 쪼갤 근거가 나타날 때만 쪼갠다. 기본은 단순.
2. **측정 전 숫자 목표 금지** — baseline 없이 TPS/p99/임계값 못 박지 않는다.
3. **체크포인트 원칙** — Claude가 생성한 코드를 사용자가 파일 단위로 읽고 "왜 이렇게 짰는지" 설명 가능할 때만 커밋. 학습 보호 장치.
4. **각 사이클 한 주제만** — 욕심 금지.
5. **Before/After 수치로만 주장** — "튜닝했다" 대신 "p99 X → Y".
6. **실패 테스트 = 다음 사이클 출발점** — 의도적 실패 재현 테스트로 선언.

## 테스트 관례

- Given/When/Then 한글 주석 필수 (전역 규칙, `~/.claude/CLAUDE.md`)
- 테스트 파일 변경 커밋 전 `test-reviewer` 서브에이전트 호출 (전역 규칙). CRITICAL 있으면 커밋 차단.
- **Testcontainers로 실 DB 기반 통합 테스트**, mock 지양.
- `IntegrationTestBase` 상속해서 MySQL 공용 활용.

## 패키지 / 모듈 정책

- **단일 Gradle 모듈** 유지. 쪼갤 근거가 나타나기 전까진 패키지로만 분리.
- 패키지: `drop` / `reservation` / `common` (이후 `order` / `payment` / `outbox` 추가 예정)
- 경계는 **ArchUnit 테스트로 강제** — Cycle 0은 생략, 패키지 3개+ 될 때 `src/test/java/com/ticketreservation/architecture/ArchitectureTest.java` 로 도입 (spec §5)
- 쪼갤 트리거 미발생 시 Capacity 사이클(6)에서 "분리한다면" 문서로 대체 (spec §5)

## Git 관례

- **Cycle 0 (MVP)**: `main` 에 직접 커밋
- **Cycle 1+**: 브랜치 `cycle-N-<topic>` → PR → 머지
- 커밋 메시지: Conventional Commits (`feat` / `fix` / `refactor` / `perf` / `test` / `docs` / `chore`). 본문 한국어 OK.
- **GitHub remote**: `https://github.com/xxx-sj/ticket-reservation.git` (public)

## 블로그

- 플랫폼: **티스토리** (주력)
- 사이클 종료 시 1편 공개
- 초안은 `docs/blog/` 에 markdown으로 저장 후 티스토리 발행
- 구조 템플릿: 문제 재현 → 가설 → 수정 → 재측정(Before/After) → 남은 한계 + 다음 사이클 예고

## 기술 스택

Java 21 · Spring Boot 3.3 · Gradle Kotlin DSL · JPA(Hibernate) · MySQL 8 · Redis 7 · JUnit 5 · AssertJ · Testcontainers · Docker Compose · GitHub Actions · **k6** (Cycle 1 에서 도입).

이후 사이클 추가 예정: Redis Stream(3) · Prometheus/Grafana/JFR(4/5) · Toxiproxy(3) · ArchUnit(패키지 3+ 되면).

## 제외 범위 (영구)

- 회원가입/인증/권한
- 상품 CRUD API (시드 데이터로 대체)
- MSA 분리 (Capacity 사이클에서 **문서로만**)
- 클라우드 배포 (로컬 Docker Compose만)

## AI 하네스 사용 원칙

- brainstorming / writing-plans / executing-plans / TDD / systematic-debugging 스킬 활용
- 서브에이전트: `Explore`(리서치), `test-writer`(테스트 작성), `test-reviewer`(테스트 감사)
- 각 사이클 종료 시 **"AI가 도운 부분 vs 내가 손본 부분"** 1페이지 회고 (블로그 보조 소재)