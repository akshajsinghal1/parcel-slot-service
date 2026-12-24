// Traffic for scripts/test-rolling-update.sh, which replaces every copy of the app while this runs.
// It sends POST requests, because k6 quietly repeats a GET that gets no answer.
import http from 'k6/http';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';

export const options = {
  scenarios: {
    shoppers: {
      executor: 'constant-arrival-rate',
      rate: 200,
      timeUnit: '1s',
      duration: __ENV.DURATION || '2m',
      preAllocatedVUs: 50,
    },
  },
  thresholds: { http_req_failed: ['rate==0'] },
};

// Nobody has this booking, so the app must answer every request with 404.
const notFound = { responseCallback: http.expectedStatuses(404) };

export default function () {
  http.post(`${BASE_URL}/api/v1/bookings/00000000-0000-0000-0000-000000000000/cancel`, null, notFound);
}
