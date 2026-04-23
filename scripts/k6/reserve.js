// Cycle 1 — 동시성 baseline 및 락별 재측정용 k6 시나리오.
//
// 시나리오: 고정 드롭(DROP_ID) 하나를 향해 VUS 명이 ITER 회씩 POST.
// Java 통합 테스트(TOTAL_STOCK=50, THREADS=100, ITER=1)와 동일한 구조를 VU 차원에서 복제.
//
// 파라미터 (모두 env로 override):
//   VUS        (default 100)  — 동시 VU 수
//   ITER       (default 1)    — VU당 iteration
//   DROP_ID    (default 1)    — 대상 drop_item.id
//   BASE_URL   (default http://localhost:8080)
//
// 실행:
//   k6 run scripts/k6/reserve.js
//   VUS=100 ITER=1 DROP_ID=1 k6 run scripts/k6/reserve.js
//   k6 run scripts/k6/reserve.js --summary-export experiments/cycle-1/baseline/k6-summary.json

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
    // 임계값은 고정하지 않는다 — 측정이 목적, 차단이 목적이 아님.
    // 락 비교 후 필요하면 Chunk 5에서 수치 추가.
    thresholds: {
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
        { headers: { 'Content-Type': 'application/json' } },
    );
    // 201 = 예약 성공, 409 = 재고 부족(락이 막은 정상 실패). 둘 다 healthy 응답.
    // 5xx / 408 / 기타는 실패로 간주.
    check(res, {
        'status is 201 or 409': (r) => r.status === 201 || r.status === 409,
    });
}