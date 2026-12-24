// Traffic for scripts/test-autoscaling.py, which runs this inside the cluster and passes the phases of the rush
// hour in PHASES. Same shoppers as booking-load.js, with one checkout for every 100 people browsing.
import { browse, checkout } from './booking-load.js';

export { browse, checkout };

const PHASES = JSON.parse(__ENV.PHASES);   // [{name, seconds, from, to}], rates in requests per second

function scenario(exec, timeUnit, { name, seconds, from, to }, startTime) {
  const perSecond = Math.max(from, to) / (exec === 'browse' ? 1 : 100);
  return {
    executor: 'ramping-arrival-rate',
    exec,
    startTime: `${startTime}s`,
    startRate: from,
    timeUnit,
    stages: [{ target: to, duration: `${seconds}s` }],
    preAllocatedVUs: Math.ceil(10 + perSecond / 5),
    maxVUs: Math.ceil(20 + perSecond),
    gracefulStop: '10s',
    tags: { phase: name },
  };
}

const scenarios = {};
const thresholds = { checks: ['rate==1'], http_req_failed: ['rate==0'] };
let start = 0;
for (const phase of PHASES) {
  scenarios[`${phase.name}-browse`] = scenario('browse', '1s', phase, start);
  scenarios[`${phase.name}-checkout`] = scenario('checkout', '100s', phase, start);
  // k6 only reports a phase separately if a threshold asks for it.
  thresholds[`http_req_duration{phase:${phase.name}}`] = ['p(95)<1000'];
  thresholds[`http_reqs{phase:${phase.name}}`] = ['count>0'];
  thresholds[`http_req_failed{phase:${phase.name}}`] = ['rate==0'];
  // Skipped shoppers carry the name of their scenario, but not its tags.
  thresholds[`dropped_iterations{scenario:${phase.name}-browse}`] = ['count>=0'];
  thresholds[`dropped_iterations{scenario:${phase.name}-checkout}`] = ['count>=0'];
  start += phase.seconds;
}

export const options = { scenarios, thresholds, summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'] };

export function setup() {
  console.log(`traffic starts at ${Date.now()}`);
}
