# ticket-reservation — Design (MVP + 전체 로드맵)

> 작성일: 2026-04-19
> 상태: 초안, brainstorming 산출물
> 다음 단계: writing-plans 스킬로 MVP 구현 계획 작성

---

## 1. 프로젝트 목적

**한 줄 요약**: 예매(재고 차감 + 결제 + 주문 확정) 도메인을 Java/Spring/JPA 스택으로 구현하고, "측정 → 가설 → 수정 → 재측정" 튜닝 사이클을 반복해 백엔드 튜닝·운영 역량 자산을 만든다.

### 배경
- 본업은 Node.js 기반(vtyle-server). Java/Spring 실전 경험 부족, JPA 깊이 부족.
- 이전 면접에서 **OOM/메모리릭 대응**, **Redis 장애 대응**, **현재 TPS 대비 스케일 업 전략** 3개 질문에 답이 약했음.
- 이 3개 질문을 **이 프로젝트 경험만으로 답할 수 있는 상태**가 궁극 목표.

### 북극성 (Level 0 성공 기준)
- **티스토리**에 사이클별 블로그 6~7편 공개.
- 위 3개 면접 질문에 이 프로젝트 경험으로 답할 수 있음 (자가 판단).
- GitHub 레포 public + README는 "면접관 2분 룰" 구조.

### 제외 목표
- 이력서 연계는 부차적. 블로그가 주력 산출물.
- MSA 분리, 클라우드 배포, 회원/인증 시스템은 범위 밖.

---

## 2. 도메인

**한정판 드롭 / 티켓 예매** — 결제 전 재고 임시 잡기(Reserve) → 결제(Pay) → 주문 확정(Confirm) → 실패 시 재고 복원(Cancel) 플로우.

### 이 도메인을 고른 이유
- 병목이 **자연스럽게** 발생: hot row 동시성 충돌, 외부 PG 호출 지연, peak traffic 등.
- JPA 학습 주제(락, 격리 수준, N+1, fetch join, HikariCP)가 이 도메인 안에서 모두 자연 발생.
- 타겟 채용 JD(무신사/크림/쿠팡/오늘의집 등 커머스)와 도메인 매칭.

---

## 3. 프로젝트 철학 (작업 중 판단 기준)

1. **Right-sized 엔지니어링**: 쪼갤 근거가 나타날 때만 쪼갠다. 기본은 단순.
2. **측정 전 숫자 목표 설정 금지**: 사이클 진입 시 baseline 측정 후 목표 정의.
3. **체크포인트 원칙(AI 하네스)**: Claude가 코드 생성해도, 본인이 파일 단위로 읽고 "왜 이렇게 짰는지 설명 가능할 때만" 커밋.
4. **각 사이클은 한 주제만**: 욕심 금지.
5. **Before/After 수치로만 주장**: "튜닝했다" 대신 "p99 X → Y로 변화".
6. **실패 테스트 = 출발점**: 의도적 실패 재현 테스트로 다음 사이클의 시작 선언.

---

## 4. 사이클 로드맵

각 사이클 산출물 4종: **코드(PR) + 테스트 + 블로그 1편 + 면접 대응 메모 1개**.

| # | 주제 | 핵심 내용 |
|---|------|-----------|
| 0 | **MVP + 오버셀 재현** | Spring Boot + JPA 스캐폴딩, DropItem/Reservation 엔티티, 예약 API, ArchUnit 의존성 규칙, CI. **락 없이 오버셀 재현 테스트로 사이클 1의 시작점 선언**. |
| 1 | 동시성 | JPA 낙관적 락 / 비관적 락 / Redis 분산락 3종 비교. 트랜잭션 격리 수준 실험. |
| 2 | 쿼리/인덱스 | 대량 시드(현실적 80/20 분포) → slow query → 인덱스 설계 → HikariCP 튜닝. |
| 3 | 캐시/MQ/장애 대응 | Redis 캐시(재고 조회) + Redis Stream Outbox + 결제 Mock + **멱등성(Idempotency-Key)** + Toxiproxy 장애 주입 + 서킷 브레이커. |
| 4 | 모니터링 | Prometheus + Grafana + JVM/DB 메트릭 + **구조화 로그 + Correlation ID(MDC)** + SLO + 알림 룰. |
| 5 | GC/OOM | OOM 인위 재현 → heap dump → G1/ZGC 비교 → **OOM 대응 플레이북** 문서. |
| 6 | Capacity Planning | 각 구간 한계 측정 + **"언제 Kafka로 갈 것인가" 판단 문서** + 2x/10x/100x 스케일 로드맵. |

### 타임라인
- 평일 야간 + 주말 페이스.
- 전체 6~8주 예상 (사이클당 주말 1~2회).
- MVP(사이클 0)는 오늘 완료 목표.

---

## 5. 아키텍처

### 기본: 단일 Gradle 모듈 + 패키지 기반 경계

```
src/main/java/com/<org>/ticketreservation/
├── drop/            # DropItem (상품)
├── reservation/     # Reservation (예약)
├── order/           # Order (사이클 3 이후)
├── payment/         # Payment (사이클 3 이후)
├── outbox/          # Outbox (사이클 3 이후)
├── common/          # 공통 예외, 설정, 공유 값 객체
└── TicketReservationApplication.java
```

**경계 강제**: ArchUnit 테스트
- `*.domain` → `*.infrastructure.*` 의존 금지
- 도메인 패키지 간 무분별한 교차 참조 감지
- 테스트 실패 = 경계 위반 = CI 실패

### 쪼갤 트리거 (미리 정의)
| 트리거 | 조치 |
|--------|------|
| 빌드 시간 >30초 | Gradle 멀티모듈 고려 |
| 테스트가 느려서 JUnit 태그로 분리 안 됨 | 테스트 모듈 분리 |
| ArchUnit만으로 순수성 유지 불가 | 도메인 모듈 분리 |
| 위 셋 다 solo 프로젝트에선 거의 발생 안 함 | → Capacity 사이클에서 "분리한다면" **문서로 대체** |

---

## 6. 기술 스택 (근거 포함)

| 항목 | 확정 | 근거 |
|------|------|------|
| JVM 언어 | Java 21 (LTS) | 본인이 Java 익숙. Kotlin은 학습 포커스 흐림. |
| 프레임워크 | Spring Boot 3.3.x | 표준. |
| 빌드 | Gradle + Kotlin DSL | 현대 관례. |
| ORM | JPA (Hibernate) | 본인 약점 영역, 학습 대상. QueryDSL은 필요 시점에 도입. |
| DB | MySQL 8 | JD 빈도 최상위. |
| 캐시 | Redis 7 | — |
| MQ (cycle 3) | Redis Stream | 이 프로젝트 규모에 right-sized. Kafka는 cycle 6에서 도입 판단. |
| 모니터링 | Prometheus + Grafana + Actuator | 무료, 실무 표준. |
| 로그 | Logback + JSON + MDC(Correlation ID) | 구조화 로그 필수. |
| 테스트 | JUnit 5 + AssertJ + Testcontainers + Mockito | 실 DB/Redis 기반 통합 테스트. |
| 부하 | k6 | 스크립트 간결, Grafana 연동 쉬움. |
| 장애 주입 | Toxiproxy | latency 주입은 Toxiproxy만 가능. |
| JVM 프로파일 | JFR | async-profiler는 필요 시점에 추가 판단. |
| 컨테이너 | Docker Compose | 로컬 충분. |
| CI | GitHub Actions | 무료, 간단. |
| API 에러 | RFC 7807 (Problem Details) | 일관된 포맷. |

### 보류/이후 결정
- **Kafka**: Redis Stream 한계 측정 후 cycle 6에서 도입 판단 (마이그레이션 POC 옵션).
- **QueryDSL**: 동적 쿼리 복잡해지면 도입.
- **async-profiler**: JFR만으로 부족하면 도입.

---

## 7. 성공 기준 (3계층)

### Level 0 — 북극성 (선확정)
- 블로그 편수 (사이클별 1편, 총 6~7편 공개).
- 면접 3개 질문에 프로젝트 경험으로 답변 가능 (자가 판단).
- GitHub public, README "면접관 2분 룰" 구조.

### Level 1 — 사이클 목표 (**사이클 진입 시점에 정의**)
사이클 시작 시 루틴:
1. baseline 측정 (k6 1회, 현재 상태 스냅샷).
2. 측정값 기반으로 그 사이클의 목표 정의 ("현재 X → 목표 Y").
3. 목표 달성 시 사이클 종료.

**이 문서에선 Level 1 숫자 목표를 선확정하지 않는다** (측정 없는 숫자는 추측).

### Level 2 — DoD (공통 체크리스트, 선확정)
각 PR 기준:
- [ ] 코드 머지
- [ ] 테스트 통과 (단위/통합/관련 시 동시성·장애 주입)
- [ ] ArchUnit 통과
- [ ] CI 그린

각 사이클 종료 기준:
- [ ] 위 PR DoD + 블로그 1편 공개 + 면접 메모 1개 작성

---

## 8. MVP (Cycle 0 — 오늘)

### 8.1 목표
**동작하는 재고 예약 API + 오버셀 재현 테스트**.

### 8.2 엔티티

```
DropItem
  - id (PK)
  - name
  - totalStock
  - availableStock
  - createdAt / updatedAt

Reservation
  - id (PK)
  - dropItemId (FK)
  - userId (String, 인증 없음 — 헤더/본문으로 전달)
  - quantity
  - status (enum: PENDING — 오늘은 이 값만 사용)
  - createdAt
```

**축소판 원칙**: `status`는 `PENDING` 고정. 상태 전이·TTL·만료 처리는 이후 사이클.

### 8.3 API (1개만)

`POST /api/drops/{dropId}/reservations`

- Request: `{ "userId": "...", "quantity": N }`
- 동작: 재고 체크 → `availableStock` 감소 → `Reservation(PENDING)` 생성
- 트랜잭션: 단일, **락 없음** (의도적 — 사이클 1에서 해결)
- 재고 부족 시 RFC 7807 형식 4xx 응답

### 8.4 테스트 (4종)

| 유형 | 내용 |
|------|------|
| 통합 (정상) | Testcontainers + MySQL, 정상 예약 1건 |
| 통합 (예외) | 재고 부족 → 4xx + RFC 7807 |
| **동시성 재현** | `CountDownLatch`로 100 스레드 동시 요청 → **오버셀 발생 확인**. 이 테스트가 "실패 재현으로 성공"하는 것이 MVP 완료 조건 |
| ArchUnit | 패키지 의존성 규칙 |

**Given/When/Then 한글 주석** 필수 (전역 테스트 컨벤션).

### 8.5 세팅

- Spring Boot 3.3 + Java 21 + Gradle Kotlin DSL
- Docker Compose: MySQL + Redis (Redis는 설치만, MVP에선 사용 안 함)
- GitHub Actions CI: `./gradlew test` 자동 실행
- RFC 7807 공통 예외 핸들러

### 8.6 MVP DoD (오늘 기준)
- [ ] `POST /api/drops/{dropId}/reservations` 동작 (수동 curl 확인)
- [ ] 테스트 4종 통과 (동시성 재현 테스트는 "오버셀 발생 확인"으로 통과)
- [ ] CI 그린
- [ ] 첫 커밋 머지
- [ ] README 초안 (1-pager) 포함

### 8.7 MVP에서 의도적으로 제외 (이후 사이클로)
- 락 / 동시성 방어 → cycle 1
- Order / Payment / Outbox → cycle 3
- Redis 캐시 / MQ → cycle 3
- 결제 흐름 / 상태 전이 → cycle 3
- 인증 / 회원 → 영구 제외
- 상품 CRUD API → 영구 제외 (시드로 대체)
- TTL / 만료 처리 → 별도 사이클

---

## 9. 블로그 / 포트폴리오 전략

### 플랫폼
- **티스토리** (주력)
- GitHub README (보조, 전체 목차 + 사이클 링크)

### 사이클별 블로그 구조 (템플릿)
1. 문제 재현 (측정값 포함)
2. 가설
3. 수정 (코드 링크)
4. 재측정 (Before/After)
5. 남은 한계 + 다음 사이클 예고

### PR 본문 표준
- 블로그 링크
- Before/After 수치 표
- 주요 의사결정 + 대안

### README "면접관 2분 룰"
1. 한 줄 요약 + 아키텍처 다이어그램
2. 주요 수치 (TPS, p99, 커버리지 등 — 사이클 진행되며 채움)
3. 튜닝 루프 목차 → 각 블로그 링크
4. 면접 단골 질문 → 답변 섹션
5. 기술 스택 + 실행 방법

---

## 10. 이중 하네스 전략

### AI 코딩 하네스 (Claude Code)
- brainstorming / writing-plans / executing-plans / TDD / systematic-debugging 스킬 활용.
- 서브에이전트: Explore(리서치), test-writer(테스트 작성), test-reviewer(테스트 감사).
- CLAUDE.md로 프로젝트 규칙 고정.
- **체크포인트 원칙**: 각 커밋 전 본인이 파일 단위로 읽고 설명 가능한지 검증. 학습 보호 장치.

### 테스트/실험 하네스
- `scripts/` 디렉토리: k6 스크립트 + Grafana 대시보드 JSON + 장애 주입 헬퍼.
- Docker Compose로 전체 인프라 1줄 기동.
- 실험 결과 아티팩트: `experiments/cycle-N/{before,after}.json`.

### 산출물: "AI 하네스 회고" 미니 블로그
각 사이클 끝에 "AI가 도운 부분 vs 내가 손본 부분" 1페이지 회고 → 블로그 차별화.

---

## 11. 에러/실패 시나리오 목록 (테스트 매핑)

미리 리스트업하고 어느 사이클에서 커버할지 명시.

| 시나리오 | 커버 사이클 |
|----------|-------------|
| 오버셀 (동시 차감) | 1 |
| 중복 결제 (재시도 요청) | 3 (멱등성) |
| 재고 복원 실패 | 3 (Outbox 재처리) |
| PG 타임아웃 | 3 (서킷 브레이커) |
| Redis 연결 끊김 | 3 (장애 주입, fallback) |
| DB deadlock | 1 (비관적 락 실험 중) |
| Outbox 중복 발행 | 3 (멱등성) |
| 메모리 leak / OOM | 5 |
| Connection pool 고갈 | 2 (HikariCP 튜닝) |

---

## 12. Git / 작업 관례

- **브랜치**: 사이클별 (`cycle-0-mvp`, `cycle-1-concurrency`, ...). 사이클 종료 시 main으로 PR 머지.
- **커밋 메시지**: Conventional Commits (`feat:`, `fix:`, `refactor:`, `perf:`, `test:`, `docs:`). 한국어 본문 OK.
- **테스트 변경 커밋 전**: `test-reviewer` 서브에이전트로 리뷰 확인 (전역 규칙).
- **작성 중 글 / 회고**는 `docs/blog/` 에 markdown으로 보관 후 티스토리 발행.

---

## 13. 진행 순서 (오늘)

1. ✅ 이 spec 확정 + 커밋.
2. `writing-plans` 스킬로 **MVP 구현 계획** 작성.
3. `executing-plans` 스킬로 MVP 구현 (체크포인트 준수).
4. MVP DoD 전 항목 통과 → 첫 커밋 머지.
5. (여유 있으면) README 초안 + 티스토리 "프로젝트 소개" 글 1편.

---

## 14. 미결 / 이후 결정

- GitHub 레포 public/private 시점 → 사이클 1 종료 후 public 권장.
- 티스토리 블로그 URL / 계정 → 사이클 0 종료 전에 준비.
- 실제 Kafka 마이그레이션 POC 여부 → 사이클 6 진입 시점에 시간 여유 보고 판단.
- Kotlin 실험 (1 엔티티 전환) → 사이클 6 이후 여유 있으면 보너스.
