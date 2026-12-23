// Load test with k6. Runs in Docker, so nothing to install:
//   docker run --rm -i --network parcel-slots_default -e BASE_URL=http://app:8080 grafana/k6:2.3.0 run - < load/booking-load.js
//
// Two traffic shapes at once: many shoppers browsing windows (cache-heavy reads) and a steady
// stream placing holds (writes that contend on the same slots).
import http from 'k6/http';
import { check } from 'k6';
import exec from 'k6/execution';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const HUBS = ['HUB-EAST-1', 'HUB-CENTRAL-1', 'HUB-WEST-1'];

export const options = {
  scenarios: {
    browse: {
      executor: 'constant-arrival-rate',
      exec: 'browse',
      rate: 200,
      timeUnit: '1s',
      duration: '1m',
      preAllocatedVUs: 50,
    },
    hold: {
      executor: 'constant-arrival-rate',
      exec: 'hold',
      rate: 20,
      timeUnit: '1s',
      duration: '1m',
      preAllocatedVUs: 20,
    },
  },
  thresholds: {
    'http_req_duration{scenario:browse}': ['p(95)<100'],
    'http_req_duration{scenario:hold}': ['p(95)<250'],
    http_req_failed: ['rate<0.01'],
  },
};

// A full slot (409) is a correct answer under load, not a failure.
http.setResponseCallback(http.expectedStatuses(200, 201, 409));

function deliveryDate(daysAhead) {
  const d = new Date(Date.now() + daysAhead * 24 * 60 * 60 * 1000);
  return d.toISOString().slice(0, 10);
}

function pick(list) {
  return list[Math.floor(Math.random() * list.length)];
}

export function browse() {
  const res = http.get(`${BASE_URL}/api/v1/hubs/${pick(HUBS)}/slots?date=${deliveryDate(2)}`,
    { tags: { name: 'GET /hubs/{hub}/slots' } });
  check(res, { 'availability 200': (r) => r.status === 200 });
}

export function hold() {
  const slots = http.get(`${BASE_URL}/api/v1/hubs/${pick(HUBS)}/slots?date=${deliveryDate(3)}`,
    { tags: { name: 'GET /hubs/{hub}/slots' } }).json();
  const slot = pick(slots);
  const id = `${exec.scenario.iterationInTest}-${Date.now()}`;
  const res = http.post(`${BASE_URL}/api/v1/holds`,
    JSON.stringify({ slotId: slot.slotId, orderId: `LOAD-${id}` }),
    {
      headers: { 'Content-Type': 'application/json', 'Idempotency-Key': `load-${id}` },
      tags: { name: 'POST /holds' },
    });
  check(res, { 'hold placed or slot full': (r) => r.status === 201 || r.status === 409 });
}
