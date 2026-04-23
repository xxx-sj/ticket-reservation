# ticket-reservation

한정판 드롭/티켓 예매 도메인 기반 백엔드 학습·튜닝 프로젝트.

"측정 → 가설 → 수정 → 재측정" 루프를 도메인에 얹어, 사이클마다 블로그 1편씩 기록한다.

## 현재 상태

**Cycle 0 (MVP) 완료** · **Cycle 1 (동시성) 완료**

- `POST /api/drops/{dropId}/reservations` — 201 + Location · 공통 에러 포맷 `{status, code, message, errors?}`
- **락 전략 2종 구현**: 비관적 락 (`SELECT FOR UPDATE`, default) + 조건부 원자 UPDATE
- **락 전략 2종 배제**: 낙관적 락 (hot row 전제 불일치) · Redis 분산락 (단일 DB 에 redundant) — 근거 문서화
- 동시성 회귀 테스트 2종 + Testcontainers 기반 통합 테스트

### Cycle 1 Before/After 수치

100 VU × 1 iter, 재고 100, AWS t4g.micro 근사 환경(docker MySQL cpus=2/mem=1g + JVM heap 512MB):

| 지표 | baseline (락 없음) | 비관적 락 | 조건부 원자 UPDATE |
|------|------------------:|----------:|-------------------:|
| p99 (ms)    | 541 | 759 | **588** |
| TPS (req/s) | 182 | 130 | **168** |
| **오버셀** 건수 | **89** | **0** | **0** |
| DB 정합성 | ❌ | ✅ | ✅ |

상세: [`experiments/cycle-1/comparison.md`](experiments/cycle-1/comparison.md) · 회고 블로그: [`docs/blog/2026-04-23-cycle-1-concurrency.md`](docs/blog/2026-04-23-cycle-1-concurrency.md)

## 튜닝 루프 목차

| # | 주제 | 상태 |
|---|------|------|
| 0 | MVP + 오버셀 재현 | ✅ |
| 1 | 동시성 (비관적 락 · 조건부 원자 UPDATE · 배제 2종) | ✅ |
| 2 | 쿼리/인덱스 + HikariCP | 예정 |
| 3 | 캐시 + Redis Stream Outbox + 장애 대응 + 멱등성 | 예정 |
| 4 | 모니터링 + 구조화 로그 + SLO | 예정 |
| 5 | GC/OOM 플레이북 | 예정 |
| 6 | Capacity Planning (Kafka 도입 판단 포함) | 예정 |

## 실행

### 로컬 인프라 기동
```bash
docker compose up -d
```

### 테스트 (Testcontainers 기반, Docker 데몬 필요)
```bash
./gradlew test
```

### 앱 실행
```bash
./gradlew bootRun
```

## 기술 스택

Java 21 · Spring Boot 3.3 · Gradle Kotlin DSL · JPA + MySQL 8 · JUnit 5 + Testcontainers + AssertJ · **k6** (Cycle 1).

(ArchUnit · Redis Stream · Prometheus/Grafana · Toxiproxy 는 이후 사이클에서 도입.)

## 관련 문서

- [설계 문서](docs/specs/2026-04-19-mvp-design.md)
- [MVP 구현 계획](docs/plans/2026-04-19-mvp.md)