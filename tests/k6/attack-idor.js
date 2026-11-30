import http from 'k6/http';
import { check } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://backend:8080';

export const options = {
  vus: 1,
  iterations: 1,
};

function login(username, password) {
  const res = http.post(
    `${BASE_URL}/api/auth/login`,
    JSON.stringify({ username, password }),
    { headers: { 'Content-Type': 'application/json', 'X-Load-Client': `idor-${username}` } }
  );
  return res.json('token');
}

export default function () {
  const tokenVictim = login('cliente1', 'Cli1@123');
  const tokenAttacker = login('cliente2', 'Cli2@123');

  // 1. Vitima cria notificacao confidencial
  const createRes = http.post(
    `${BASE_URL}/api/notifications`,
    JSON.stringify({
      channel: 'SMS',
      recipient: '+5511999998888',
      subject: 'Token Bancario Privado',
      payload: '{"otp":"773912"}',
      maxAttempts: 3,
      simulateFailures: 0,
    }),
    {
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${tokenVictim}`,
        'X-Load-Client': 'idor-victim',
      },
    }
  );
  check(createRes, { 'vitima criou notificacao (202)': (r) => r.status === 202 });
  const victimId = createRes.json('id');

  const attackerHeaders = {
    Authorization: `Bearer ${tokenAttacker}`,
    'X-Load-Client': 'idor-attacker',
  };

  // 2. Ataque IDOR direto com UUID da vitima
  const idorRes = http.get(`${BASE_URL}/api/notifications/${victimId}`, { headers: attackerHeaders });
  check(idorRes, {
    'IDOR bloqueado com 403 Forbidden': (r) => r.status === 403,
    'nenhum dado sensivel vazado': (r) => !r.body.includes('773912'),
  });

  // 3. Enumeracao de IDs sequenciais e payloads maliciosos
  const probes = ['1', '2', '9999', "' OR 1=1 --", '..%2Fdlq', '00000000-0000-0000-0000-000000000000'];
  for (const probe of probes) {
    const res = http.get(`${BASE_URL}/api/notifications/${encodeURIComponent(probe)}`, { headers: attackerHeaders });
    check(res, {
      [`probe ${probe} rejeitado (400/404)`]: (r) => r.status === 400 || r.status === 404,
    });
  }

  // 4. Escalacao de privilegio tentando acessar DLQ e reprocessar
  const dlqGet = http.get(`${BASE_URL}/api/dlq`, { headers: attackerHeaders });
  const dlqReproc = http.post(`${BASE_URL}/api/dlq/${victimId}/reprocess`, '{}', {
    headers: { ...attackerHeaders, 'Content-Type': 'application/json' },
  });
  const secEvents = http.get(`${BASE_URL}/api/security/events`, { headers: attackerHeaders });

  check(dlqGet, { 'acesso a DLQ negado (403)': (r) => r.status === 403 });
  check(dlqReproc, { 'reprocesso DLQ negado (403)': (r) => r.status === 403 });
  check(secEvents, { 'auditoria seguranca negada (403)': (r) => r.status === 403 });
}
