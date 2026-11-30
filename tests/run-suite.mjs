import http from 'node:http';
import https from 'node:https';
import fs from 'node:fs';
import path from 'node:path';
import { performance } from 'node:perf_hooks';

const BASE_URL = (process.env.BASE_URL || 'http://localhost:8080').replace(/\/+$/, '');
const SCALE_LEVELS = (process.env.SCALE_LEVELS || '100,1000,10000,100000')
  .split(',')
  .map((v) => parseInt(v.trim(), 10))
  .filter((n) => Number.isFinite(n) && n > 0);

const parsedBase = new URL(BASE_URL);
const isHttps = parsedBase.protocol === 'https:';
const transport = isHttps ? https : http;

const sharedAgent = new transport.Agent({
  keepAlive: true,
  maxSockets: 256,
  maxFreeSockets: 128,
  keepAliveMsecs: 15000,
});

function request(method, reqPath, { headers = {}, body = null, timeoutMs = 20000 } = {}) {
  return new Promise((resolve) => {
    const start = performance.now();
    const bodyBuf = body != null
      ? (typeof body === 'string' ? Buffer.from(body, 'utf8') : Buffer.from(JSON.stringify(body), 'utf8'))
      : null;

    const reqHeaders = { ...headers };
    if (bodyBuf) {
      if (!reqHeaders['Content-Type']) reqHeaders['Content-Type'] = 'application/json';
      reqHeaders['Content-Length'] = Buffer.byteLength(bodyBuf);
    }

    const req = transport.request(
      {
        hostname: parsedBase.hostname,
        port: parsedBase.port || (isHttps ? 443 : 80),
        path: reqPath,
        method,
        headers: reqHeaders,
        agent: sharedAgent,
        timeout: timeoutMs,
      },
      (res) => {
        const chunks = [];
        res.on('data', (c) => chunks.push(c));
        res.on('end', () => {
          const durationMs = performance.now() - start;
          const text = Buffer.concat(chunks).toString('utf8');
          let json = null;
          try {
            json = text ? JSON.parse(text) : null;
          } catch {
            json = null;
          }
          resolve({ status: res.statusCode, headers: res.headers, text, json, durationMs, error: null });
        });
      }
    );

    req.on('timeout', () => {
      req.destroy(new Error('ETIMEDOUT'));
    });

    req.on('error', (err) => {
      resolve({
        status: 0,
        headers: {},
        text: '',
        json: null,
        durationMs: performance.now() - start,
        error: err.message,
      });
    });

    if (bodyBuf) req.write(bodyBuf);
    req.end();
  });
}

function percentile(sorted, p) {
  if (!sorted.length) return 0;
  const idx = Math.min(sorted.length - 1, Math.floor((p / 100) * sorted.length));
  return Number(sorted[idx].toFixed(2));
}

async function sleep(ms) {
  return new Promise((r) => setTimeout(r, ms));
}

async function login(username, password, simClient) {
  const res = await request('POST', '/api/auth/login', {
    headers: { 'X-Load-Client': simClient || `login-${username}` },
    body: { username, password },
  });
  if (res.status !== 200 || !res.json?.token) {
    throw new Error(`Falha ao autenticar ${username}: HTTP ${res.status} ${res.text}`);
  }
  return res.json.token;
}

async function waitForStatus(id, token, expectedStatus, timeoutMs = 10000) {
  const deadline = Date.now() + timeoutMs;
  let last = null;
  while (Date.now() < deadline) {
    const res = await request('GET', `/api/notifications/${id}`, {
      headers: { Authorization: `Bearer ${token}`, 'X-Load-Client': 'func-poll' },
    });
    if (res.status === 200 && res.json?.notification) {
      last = res.json;
      if (last.notification.status === expectedStatus) return last;
    }
    await sleep(150);
  }
  return last;
}

async function runFunctionalTests(adminToken) {
  console.log('\n=== [1/4] TESTE FUNCIONAL: FILA -> RETRY -> DLQ -> REPROCESSAMENTO ===');

  // 1. Retry transitorio (2 falhas -> entrega na 3a)
  const retryCreate = await request('POST', '/api/notifications', {
    headers: { Authorization: `Bearer ${adminToken}`, 'X-Load-Client': 'func-1' },
    body: {
      channel: 'EMAIL',
      recipient: 'retry-check@empresa.com.br',
      subject: 'Validacao Retry Exponencial',
      payload: '{"caso":"retry"}',
      maxAttempts: 3,
      simulateFailures: 2,
    },
  });
  const retryId = retryCreate.json?.id;
  const retryResult = await waitForStatus(retryId, adminToken, 'DELIVERED', 15000);
  const retryPassed =
    retryCreate.status === 202 &&
    retryResult?.notification?.status === 'DELIVERED' &&
    retryResult?.notification?.attemptCount === 3;

  // 2. Falha permanente -> DLQ -> Reprocessamento -> DELIVERED
  const dlqCreate = await request('POST', '/api/notifications', {
    headers: { Authorization: `Bearer ${adminToken}`, 'X-Load-Client': 'func-2' },
    body: {
      channel: 'WEBHOOK',
      recipient: 'https://destino-instavel.local/hook',
      subject: 'Validacao DLQ e Replay',
      payload: '{"caso":"dlq"}',
      maxAttempts: 3,
      simulateFailures: -1,
    },
  });
  const dlqId = dlqCreate.json?.id;
  const dlqState = await waitForStatus(dlqId, adminToken, 'DLQ', 15000);
  const enteredDlq = dlqState?.notification?.status === 'DLQ';

  const reprocRes = await request('POST', `/api/dlq/${dlqId}/reprocess`, {
    headers: { Authorization: `Bearer ${adminToken}`, 'X-Load-Client': 'func-3' },
    body: { clearSimulatedFailure: true },
  });
  const afterReproc = await waitForStatus(dlqId, adminToken, 'DELIVERED', 10000);
  const dlqReprocessPassed =
    enteredDlq &&
    reprocRes.status === 202 &&
    afterReproc?.notification?.status === 'DELIVERED' &&
    afterReproc?.notification?.reprocessCount === 1;

  console.log(`  Retry transitorio (3 tentativas -> DELIVERED): ${retryPassed ? 'PASSOU' : 'FALHOU'}`);
  console.log(`  Roteamento para DLQ + Reprocessamento -> DELIVERED: ${dlqReprocessPassed ? 'PASSOU' : 'FALHOU'}`);

  return {
    passed: retryPassed && dlqReprocessPassed,
    retryPassed,
    dlqReprocessPassed,
    retryAttemptsRecorded: retryResult?.attempts?.length || 0,
    dlqTotalAttemptsRecorded: afterReproc?.attempts?.length || 0,
  };
}

async function runIdorAttackTests() {
  console.log('\n=== [2/4] SIMULACAO DE ATAQUE POR ID (IDOR / ENUMERACAO / ESCALACAO) ===');
  const victimToken = await login('cliente1', 'Cli1@123', 'sec-victim');
  const attackerToken = await login('cliente2', 'Cli2@123', 'sec-attacker');

  // Vitima cria 3 notificacoes confidenciais
  const victimIds = [];
  for (let i = 0; i < 3; i++) {
    const r = await request('POST', '/api/notifications', {
      headers: { Authorization: `Bearer ${victimToken}`, 'X-Load-Client': 'sec-victim' },
      body: {
        channel: 'SMS',
        recipient: `+551199990000${i}`,
        subject: `Dados Confidenciais #${i}`,
        payload: `SEGREDO_OTP_${i}_99281`,
      },
    });
    if (r.json?.id) victimIds.push(r.json.id);
  }

  // Ataque 1: IDOR direto com UUIDs da vitima
  let idorBlocked = 0;
  let dataLeaked = 0;
  for (const id of victimIds) {
    const r = await request('GET', `/api/notifications/${id}`, {
      headers: { Authorization: `Bearer ${attackerToken}`, 'X-Load-Client': 'sec-attacker-idor' },
    });
    if (r.status === 403 || r.status === 404) idorBlocked++;
    if (r.text.includes('SEGREDO_OTP_')) dataLeaked++;
  }

  // Ataque 2: Enumeracao de IDs sequenciais, SQLi e Path Traversal
  const probes = ['1', '2', '100', '-1', "' OR '1'='1", '1; DROP TABLE notification_events;--', '..%2Fdlq', '00000000-0000-0000-0000-000000000000'];
  let probesBlocked = 0;
  for (const p of probes) {
    const r = await request('GET', `/api/notifications/${encodeURIComponent(p)}`, {
      headers: { Authorization: `Bearer ${attackerToken}`, 'X-Load-Client': 'sec-attacker-probe' },
    });
    if (r.status === 400 || r.status === 403 || r.status === 404) probesBlocked++;
  }

  // Ataque 3: Escalacao de privilegio em endpoints administrativos
  const privChecks = [
    await request('GET', '/api/dlq', { headers: { Authorization: `Bearer ${attackerToken}`, 'X-Load-Client': 'sec-attacker-priv' } }),
    await request('POST', `/api/dlq/${victimIds[0]}/reprocess`, { headers: { Authorization: `Bearer ${attackerToken}`, 'X-Load-Client': 'sec-attacker-priv' }, body: {} }),
    await request('POST', '/api/dlq/reprocess-all', { headers: { Authorization: `Bearer ${attackerToken}`, 'X-Load-Client': 'sec-attacker-priv' }, body: {} }),
    await request('GET', '/api/security/events', { headers: { Authorization: `Bearer ${attackerToken}`, 'X-Load-Client': 'sec-attacker-priv' } }),
  ];
  const privBlocked = privChecks.filter((r) => r.status === 403).length;

  const passed = idorBlocked === victimIds.length && dataLeaked === 0 && probesBlocked === probes.length && privBlocked === privChecks.length;
  console.log(`  IDOR direto bloqueado: ${idorBlocked}/${victimIds.length} (vazamentos: ${dataLeaked})`);
  console.log(`  Sondagens/SQLi/Enum de ID bloqueadas: ${probesBlocked}/${probes.length}`);
  console.log(`  Escalacao de privilegio (DLQ/Auditoria) bloqueada: ${privBlocked}/${privChecks.length}`);
  console.log(`  Resultado Ataque por ID: ${passed ? 'DEFESA EFETIVA (PASSOU)' : 'FALHOU'}`);

  return { passed, idorBlocked, totalIdorAttempts: victimIds.length, dataLeaked, probesBlocked, totalProbes: probes.length, privBlocked, totalPrivAttempts: privChecks.length };
}

async function runOverloadAttackTests() {
  console.log('\n=== [3/4] SIMULACAO DE ATAQUE DE SOBRECARGA (FLOOD / BRUTE-FORCE / PAYLOAD BOMB) ===');
  const attackerToken = await login('cliente2', 'Cli2@123', 'overload-attacker-init');
  const legitToken = await login('cliente1', 'Cli1@123', 'overload-legit-init');

  // 1. Rajada flood de um mesmo atacante (250 reqs simultaneas)
  const floodTotal = 250;
  const floodPromises = Array.from({ length: floodTotal }, (_, i) =>
    request('POST', '/api/notifications', {
      headers: { Authorization: `Bearer ${attackerToken}`, 'X-Load-Client': 'attacker-bot-01' },
      body: { channel: 'EMAIL', recipient: `flood${i}@alvo.test`, subject: 'Flood', payload: 'spam' },
    })
  );

  // Enquanto o ataque acontece, usuario legitimo faz 10 requisicoes
  const legitPromises = Array.from({ length: 10 }, (_, i) =>
    request('POST', '/api/notifications', {
      headers: { Authorization: `Bearer ${legitToken}`, 'X-Load-Client': `legit-client-${i}` },
      body: { channel: 'EMAIL', recipient: `legit${i}@empresa.com.br`, subject: 'Operacao Normal', payload: '{"ok":true}' },
    })
  );

  const [floodResults, legitResults] = await Promise.all([Promise.all(floodPromises), Promise.all(legitPromises)]);
  const floodAccepted = floodResults.filter((r) => r.status === 202).length;
  const floodBlocked429 = floodResults.filter((r) => r.status === 429).length;
  const legitAccepted = legitResults.filter((r) => r.status === 202).length;

  // 2. Ataque de Payload Bomb (> 64KB)
  const bigBody = JSON.stringify({
    channel: 'WEBHOOK',
    recipient: 'https://alvo.test/hook',
    subject: 'Payload Bomb',
    payload: 'A'.repeat(110000),
  });
  const bombRes = await request('POST', '/api/notifications', {
    headers: { Authorization: `Bearer ${attackerToken}`, 'X-Load-Client': 'attacker-bomb' },
    body: bigBody,
  });

  // 3. Brute-force no endpoint de login (35 tentativas do mesmo IP/client)
  const authFlood = await Promise.all(
    Array.from({ length: 35 }, (_, i) =>
      request('POST', '/api/auth/login', {
        headers: { 'X-Load-Client': 'attacker-bruteforce' },
        body: { username: 'admin', password: `wrong-pass-${i}` },
      })
    )
  );
  const auth401 = authFlood.filter((r) => r.status === 401).length;
  const auth429 = authFlood.filter((r) => r.status === 429).length;

  const passed = floodBlocked429 > 0 && legitAccepted === 10 && bombRes.status === 413 && auth429 > 0;
  console.log(`  API Flood (${floodTotal} reqs mesmo atacante): ${floodAccepted} aceitas antes do limite, ${floodBlocked429} bloqueadas com 429`);
  console.log(`  Isolamento usuario legitimo durante flood: ${legitAccepted}/10 aceitas (202)`);
  console.log(`  Payload Bomb (110 KB): HTTP ${bombRes.status} (esperado 413)`);
  console.log(`  Brute-Force /api/auth/login (35 reqs): ${auth401}x 401 + ${auth429}x 429 (bloqueio ativo)`);
  console.log(`  Resultado Ataque Sobrecarga: ${passed ? 'DEFESA EFETIVA (PASSOU)' : 'FALHOU'}`);

  return { passed, floodTotal, floodAccepted, floodBlocked429, legitAccepted, payloadBombStatus: bombRes.status, auth401, auth429 };
}

async function runScalabilityLevel(totalUsers, token) {
  const concurrency = Math.min(totalUsers, totalUsers >= 10000 ? 220 : totalUsers >= 1000 ? 180 : 100);
  const latencies = [];
  const statusCounts = {};
  let nextIdx = 0;
  let errors = 0;

  const start = performance.now();

  async function worker() {
    while (true) {
      const idx = nextIdx++;
      if (idx >= totalUsers) break;

      const res = await request('POST', '/api/notifications', {
        headers: {
          Authorization: `Bearer ${token}`,
          'X-Load-Client': `scale-${totalUsers}-u-${idx}`,
        },
        body: {
          channel: ['EMAIL', 'SMS', 'WEBHOOK', 'PUSH'][idx % 4],
          recipient: `u${idx}@scale${totalUsers}.local`,
          subject: `Notificacao carga ${totalUsers} #${idx}`,
          payload: `{"n":${idx}}`,
          maxAttempts: 3,
          simulateFailures: 0,
        },
        timeoutMs: 30000,
      });

      latencies.push(res.durationMs);
      const code = String(res.status);
      statusCounts[code] = (statusCounts[code] || 0) + 1;
      if (res.status !== 202) errors++;
    }
  }

  await Promise.all(Array.from({ length: concurrency }, () => worker()));
  const elapsedSec = (performance.now() - start) / 1000;
  latencies.sort((a, b) => a - b);

  const accepted = statusCounts['202'] || 0;
  const rps = Number((totalUsers / Math.max(0.001, elapsedSec)).toFixed(1));
  const successRate = Number(((accepted / totalUsers) * 100).toFixed(2));

  const summary = {
    users: totalUsers,
    concurrency,
    elapsedSeconds: Number(elapsedSec.toFixed(2)),
    throughputRps: rps,
    accepted,
    errors,
    successRatePct: successRate,
    latencyMs: {
      p50: percentile(latencies, 50),
      p95: percentile(latencies, 95),
      p99: percentile(latencies, 99),
      max: percentile(latencies, 100),
    },
    statusCounts,
  };

  console.log(
    `  [${String(totalUsers).padStart(6, ' ')} usuarios] tempo=${summary.elapsedSeconds}s | ` +
    `throughput=${summary.throughputRps} req/s | sucesso=${summary.successRatePct}% | ` +
    `p50=${summary.latencyMs.p50}ms p95=${summary.latencyMs.p95}ms p99=${summary.latencyMs.p99}ms | ` +
    `HTTP=${JSON.stringify(statusCounts)}`
  );
  return summary;
}

async function main() {
  console.log(`MNotiAss Test Suite -> Target: ${BASE_URL}`);
  console.log(`Niveis de escalabilidade: ${SCALE_LEVELS.join(', ')}`);

  // Aguarda healthcheck
  let healthy = false;
  for (let i = 0; i < 30; i++) {
    const h = await request('GET', '/actuator/health');
    if (h.status === 200) {
      healthy = true;
      break;
    }
    await sleep(1000);
  }
  if (!healthy) {
    throw new Error(`Backend indisponivel em ${BASE_URL}/actuator/health`);
  }

  const adminToken = await login('admin', 'Admin@123', 'suite-admin');

  const functional = await runFunctionalTests(adminToken);
  const idorAttack = await runIdorAttackTests();
  const overloadAttack = await runOverloadAttackTests();

  console.log('\n=== [4/4] TESTES DE ESCALABILIDADE ===');
  const scaleToken = await login('cliente1', 'Cli1@123', 'scale-runner-auth');
  const scalability = [];
  for (const level of SCALE_LEVELS) {
    scalability.push(await runScalabilityLevel(level, scaleToken));
  }

  // Coleta metricas finais do motor
  await sleep(1500);
  const metricsRes = await request('GET', '/api/metrics', {
    headers: { Authorization: `Bearer ${adminToken}`, 'X-Load-Client': 'suite-metrics' },
  });

  const report = {
    executedAt: new Date().toISOString(),
    targetUrl: BASE_URL,
    functional,
    idorAttack,
    overloadAttack,
    scalability,
    finalEngineMetrics: metricsRes.json,
  };

  const outDir = path.resolve(process.cwd(), 'results');
  fs.mkdirSync(outDir, { recursive: true });
  const outPath = path.join(outDir, 'report.json');
  fs.writeFileSync(outPath, JSON.stringify(report, null, 2), 'utf8');

  console.log(`\nRelatorio salvo em: ${outPath}`);
  if (metricsRes.json) {
    console.log('Metricas finais do motor:', JSON.stringify(metricsRes.json));
  }

  sharedAgent.destroy();

  if (!functional.passed || !idorAttack.passed || !overloadAttack.passed) {
    process.exitCode = 1;
  }
}

main().catch((err) => {
  console.error('Erro fatal na suite de testes:', err);
  sharedAgent.destroy();
  process.exit(1);
});
