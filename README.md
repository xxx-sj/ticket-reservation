# ticket-reservation

한정판 드롭/티켓 예매 도메인 기반 백엔드 학습·튜닝 프로젝트.

"측정 → 가설 → 수정 → 재측정" 루프를 도메인에 얹어, 사이클마다 블로그 1편씩 기록한다.

## 현재 상태

**Cycle 0 (MVP) 완료**

- `POST /api/drops/{dropId}/reservations` 동작 (201 Created + Location)
- 공통 에러 응답 포맷 `{status, code, message, errors?}` + `ErrorCode` enum + `BusinessException`
- 테스트 구성:
  - 정상 플로우 1 (201 + DB 상태 검증)
  - 실패 플로우 3 (409 D001 재고 부족 / 404 D002 상품 없음 / 400 C001 @Valid 실패 + `errors[]`)
  - 도메인 가드 3 (재고 초과 차감 / 음수 quantity / totalStock ≤ 0)
  - 컨텍스트 smoke 1
  - **오버셀 재현 1 (Cycle 1 출발점)**
- **락 없음 → 동시 100 요청 시 오버셀 재현 관측됨** (Cycle 1에서 낙관/비관/Redis 락 3종 비교 예정)

## 튜닝 루프 목차

| # | 주제 | 상태 |
|---|------|------|
| 0 | MVP + 오버셀 재현 | ✅ |
| 1 | 동시성 (낙관/비관/Redis 락 + 격리 수준) | 예정 |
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

Java 21 · Spring Boot 3.3 · Gradle Kotlin DSL · JPA + MySQL 8 · JUnit 5 + Testcontainers + AssertJ.

(ArchUnit · Redis Stream · Prometheus/Grafana · Toxiproxy · k6 는 이후 사이클에서 도입.)

## 관련 문서

- [설계 문서](docs/specs/2026-04-19-mvp-design.md)
- [MVP 구현 계획](docs/plans/2026-04-19-mvp.md)