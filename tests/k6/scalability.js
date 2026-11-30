import http from 'k6/http';
import { check } from 'k6';
import { Counter, Trend } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://backend:8080';
const SCALE = parseInt(__ENV.SCALE_LEVEL || '100', 10);

const acceptedCounter = new Counter('notifications_accepted');
const rateLimitedCounter = new Counter('notifications_rate_limited');
const enqueueLatency = new Trend('enqueue_latency_ms');

// Mapeia 100 / 1000 / 10000 / 100000 para cenarios realistas executaveis em Docker
function buildOptions(scale) {
  if (scale <= 100) {
    return {
      scenarios: {
        users_100: {
          executor: 'per-vu-iterations',
          vus: 100,
          iterations: 1,
          maxDuration: '30s',
        },
      },
      thresholds: {
        http_req_failed: ['rate<0.02'],
        http_req_duration: ['p(95)<1500'],
      },
    };
  }
  if (scale <= 1000) {
    return {
      scenarios: {
        users_1000: {
          executor: 'shared-iterations',
          vus: 200,
          iterations: 1000,
          maxDuration: '60s',
        },
      },
      thresholds: {
        http_req_failed: ['rate<0.05'],
      },
    };
  }
  if (scale <= 10000) {
    return {
      scenarios: {
        users_10000: {
          executor: 'shared-iterations',
          vus: 400,
          iterations: 10000,
          maxDuration: '120s',
        },
      },
      thresholds: {
        http_req_failed: ['rate<0.05'],
      },
    };
  }
  return {
    scenarios: {
      users_100000: {
        executor: 'shared-iterations',
        vus: 500,
        iterations: 100000,
        maxDuration: '300s',
      },
    },
    thresholds: {
      http_req_failed: ['rate<0.10'],
    },
  };
}

export const options = buildOptions(SCALE);

export function setup() {
  const res = http.post(
    `${BASE_URL}/api/auth/login`,
    JSON.stringify({ username: 'cliente1', password: 'Cli1@123' }),
    { headers: { 'Content-Type': 'application/json', 'X-Load-Client': 'k6-setup' } }
  );
  check(res, { 'login ok': (r) => r.status === 200 });
  return { token: res.json('token') };
}

export default function (data) {
  const clientSlot = (__VU * 100000 + __ITER) % SCALE;
  const payload = JSON.stringify({
    channel: ['EMAIL', 'SMS', 'WEBHOOK', 'PUSH'][clientSlot % 4],
    recipient: `user-${clientSlot}@loadtest.local`,
    subject: `Carga ${SCALE} #${clientSlot}`,
    payload: JSON.stringify({ scale: SCALE, seq: clientSlot }),
    maxAttempts: 3,
    simulateFailures: 0,
  });

  const res = http.post(`${BASE_URL}/api/notifications`, payload, {
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${data.token}`,
      'X-Load-Client': `scale-${SCALE}-user-${clientSlot}`,
    },
  });

  enqueueLatency.add(res.timings.duration);
  if (res.status === 202) acceptedCounter.add(1);
  if (res.status === 429) rateLimitedCounter.add(1);

  check(res, {
    'status 202 Accepted': (r) => r.status === 202,
  });
}
