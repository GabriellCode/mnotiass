import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://backend:8080';

const blocked429 = new Counter('overload_blocked_429');
const blocked413 = new Counter('payload_bomb_blocked_413');
const legit202 = new Counter('legit_user_accepted_202');

export const options = {
  scenarios: {
    api_flood: {
      executor: 'shared-iterations',
      exec: 'floodAttack',
      vus: 25,
      iterations: 220,
      maxDuration: '30s',
    },
    payload_bomb: {
      executor: 'per-vu-iterations',
      exec: 'payloadBomb',
      vus: 1,
      iterations: 3,
      maxDuration: '15s',
    },
    legit_traffic_during_attack: {
      executor: 'constant-vus',
      exec: 'legitTraffic',
      vus: 2,
      duration: '8s',
    },
  },
};

export function setup() {
  const attacker = http.post(
    `${BASE_URL}/api/auth/login`,
    JSON.stringify({ username: 'cliente2', password: 'Cli2@123' }),
    { headers: { 'Content-Type': 'application/json', 'X-Load-Client': 'setup-attacker' } }
  ).json('token');

  const legit = http.post(
    `${BASE_URL}/api/auth/login`,
    JSON.stringify({ username: 'cliente1', password: 'Cli1@123' }),
    { headers: { 'Content-Type': 'application/json', 'X-Load-Client': 'setup-legit' } }
  ).json('token');

  return { attacker, legit };
}

export function floodAttack(data) {
  const res = http.post(
    `${BASE_URL}/api/notifications`,
    JSON.stringify({
      channel: 'EMAIL',
      recipient: 'flood@alvo.test',
      subject: 'Flood DoS',
      payload: 'spam',
    }),
    {
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${data.attacker}`,
        'X-Load-Client': 'single-attacker-ip',
      },
    }
  );
  if (res.status === 429) blocked429.add(1);
}

export function payloadBomb(data) {
  const hugePayload = 'X'.repeat(110000);
  const res = http.post(
    `${BASE_URL}/api/notifications`,
    JSON.stringify({
      channel: 'WEBHOOK',
      recipient: 'https://alvo.test/hook',
      subject: 'Payload Bomb',
      payload: hugePayload,
    }),
    {
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${data.attacker}`,
        'X-Load-Client': 'payload-bomb-attacker',
      },
    }
  );
  if (res.status === 413) blocked413.add(1);
  check(res, { 'payload bomb bloqueado com 413': (r) => r.status === 413 });
}

export function legitTraffic(data) {
  const res = http.post(
    `${BASE_URL}/api/notifications`,
    JSON.stringify({
      channel: 'EMAIL',
      recipient: 'legit@cliente.com.br',
      subject: 'Requisicao legitima durante ataque',
      payload: '{"ok":true}',
    }),
    {
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${data.legit}`,
        'X-Load-Client': `legit-isolated-${__VU}`,
      },
    }
  );
  if (res.status === 202) legit202.add(1);
  check(res, { 'usuario legitimo continua aceito (202)': (r) => r.status === 202 });
}
