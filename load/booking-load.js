// Load test with k6. Runs in Docker, so nothing to install:
//   docker run --rm -i --network parcel-slots_default -e BASE_URL=http://app:8080 grafana/k6:2.3.0 run - < load/booking-load.js
//
// Two traffic shapes at once: many shoppers browsing windows (cache-heavy reads) and a steady
// stream checking out (writes that contend on the same slots).
import http from 'k6/http';
import { check } from 'k6';
import exec from 'k6/execution';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const DURATION = __ENV.DURATION || '1m';
const HUBS = ['HUB-EAST-1', 'HUB-CENTRAL-1', 'HUB-WEST-1'];

export const options = {
  scenarios: {
    browse: {
      executor: 'constant-arrival-rate',
      exec: 'browse',
      rate: 200,
      timeUnit: '1s',
      duration: DURATION,
      preAllocatedVUs: 50,
    },
    checkout: {
      executor: 'constant-arrival-rate',
      exec: 'checkout',
      rate: 20,
      timeUnit: '1s',
      duration: DURATION,
      preAllocatedVUs: 20,
    },
  },
  thresholds: {
    'http_req_duration{scenario:browse}': ['p(95)<100'],
    'http_req_duration{scenario:checkout}': ['p(95)<250'],
    http_req_failed: ['rate<0.01'],
    checks: ['rate>0.99'],
  },
};

// A full slot (409) is a correct answer under load, not a failure.
http.setResponseCallback(http.expectedStatuses(200, 201, 204, 409));

// Half of the shoppers want the same day, so its slots fill up while other days still have room.
function deliveryDate() {
  const daysAhead = Math.random() < 0.5 ? 3 : 1 + Math.floor(Math.random() * 13);
  return new Date(Date.now() + daysAhead * 24 * 60 * 60 * 1000).toISOString().slice(0, 10);
}

function pick(list) {
  return list[Math.floor(Math.random() * list.length)];
}

function availability() {
  return http.get(`${BASE_URL}/api/v1/hubs/${pick(HUBS)}/slots?date=${deliveryDate()}`,
    { tags: { name: 'GET /hubs/{hub}/slots' } });
}

function post(path, name, body, key) {
  return http.post(`${BASE_URL}/api/v1${path}`, JSON.stringify(body), {
    headers: { 'Content-Type': 'application/json', 'Idempotency-Key': key },
    tags: { name },
  });
}

export function browse() {
  check(availability(), { 'availability 200': (r) => r.status === 200 });
}

export function checkout() {
  const slot = pick(availability().json());
  const id = `${exec.vu.idInTest}-${exec.vu.iterationInInstance}-${Date.now()}`;   // order ids have at most 40 characters
  const placeHold = () => post('/holds', 'POST /holds', { slotId: slot.slotId, orderId: `LOAD-${id}` }, `hold-${id}`);

  const hold = placeHold();
  check(hold, { 'hold placed or slot full': (r) => r.status === 201 || r.status === 409 });
  if (hold.status !== 201) return;
  const { holdId } = hold.json();

  // Some clients time out and send the same request again. They must get the same hold back.
  if (Math.random() < 0.1) {
    check(placeHold(), { 'retry returns the same hold': (r) => r.status === 201 && r.json('holdId') === holdId });
  }

  const outcome = Math.random();
  if (outcome < 0.5) {
    const booking = post('/bookings', 'POST /bookings', { holdId }, `book-${id}`);
    check(booking, { 'hold booked': (r) => r.status === 201 });
    if (booking.status === 201 && outcome < 0.25) {
      const cancelled = http.post(`${BASE_URL}/api/v1/bookings/${booking.json('bookingId')}/cancel`, null,
        { tags: { name: 'POST /bookings/{booking}/cancel' } });
      check(cancelled, { 'booking cancelled': (r) => r.status === 200 });
    }
  } else if (outcome < 0.8) {
    const released = http.del(`${BASE_URL}/api/v1/holds/${holdId}`, null, { tags: { name: 'DELETE /holds/{hold}' } });
    check(released, { 'hold released': (r) => r.status === 204 });
  }
  // Everyone else just leaves, and their holds expire.
}
