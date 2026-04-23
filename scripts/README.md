# scripts/

## k6 — 동시성 baseline · 락별 재측정

### 사전 조건

1. k6 설치 (macOS): `brew install k6`
2. 로컬 인프라 기동:
   ```bash
   docker compose up -d
   ```
3. 앱 실행 (별도 터미널):
   ```bash
   ./gradlew bootRun
   ```
4. seed — 대상 drop_item을 먼저 생성해야 요청이 404가 안 난다.
   ```bash
   docker exec -it tr-mysql mysql -uapp -papp ticket_reservation -e \
     "TRUNCATE TABLE reservation; DELETE FROM drop_item; \
      INSERT INTO drop_item (name, total_stock, available_stock, created_at, updated_at) \
      VALUES ('k6-seed', 100, 100, NOW(), NOW());"
   ```
   생성된 id 확인:
   ```bash
   docker exec -it tr-mysql mysql -uapp -papp ticket_reservation -e \
     "SELECT id, name, available_stock FROM drop_item;"
   ```

> Chunk 2에서 `@Version` 도입 후에는 INSERT 에 `version` 컬럼이 추가되어야 한다. 그 시점에 INSERT SQL 을 갱신.

### 실행

기본 (VUS=100, ITER=1, DROP_ID=1):
```bash
k6 run scripts/k6/reserve.js
```

파라미터 override:
```bash
VUS=100 ITER=1 DROP_ID=1 BASE_URL=http://localhost:8080 \
  k6 run scripts/k6/reserve.js
```

실험 결과 보존 (각 사이클의 experiments/ 디렉토리에 덤프):
```bash
k6 run scripts/k6/reserve.js \
  --summary-export experiments/cycle-1/baseline/k6-summary.json
```

### 보는 지표 (k6 콘솔 출력)

- `http_req_duration`: avg / med / p(95) / p(99) / max
- `http_reqs`: rate (= TPS)
- `http_req_failed`: rate (400/500/timeout 포함 실패율)
- `checks`: 201 or 409 응답 비율

그리고 **DB 최종 상태** 확인 (오버셀 여부의 직접 증거):
```bash
docker exec -it tr-mysql mysql -uapp -papp ticket_reservation -e \
  "SELECT available_stock FROM drop_item; SELECT COUNT(*) FROM reservation;"
```

### 정리

```bash
# 앱 종료 후
docker compose down
```