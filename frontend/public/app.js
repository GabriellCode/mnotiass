(() => {
  const state = {
    token: localStorage.getItem('mnotiass_token') || null,
    user: JSON.parse(localStorage.getItem('mnotiass_user') || 'null'),
    activeTab: 'queue',
    pollTimer: null
  };

  const $ = (id) => document.getElementById(id);

  function showToast(message, type = 'ok') {
    const el = $('global-toast');
    el.textContent = message;
    el.className = `inline-alert ${type}`;
    el.classList.remove('hidden');
    clearTimeout(el._t);
    el._t = setTimeout(() => el.classList.add('hidden'), 4500);
  }

  function shortId(uuid) {
    return uuid ? uuid.slice(0, 8) : '-';
  }

  function fmtTime(iso) {
    if (!iso) return '-';
    try {
      return new Date(iso).toLocaleTimeString('pt-BR', { hour12: false });
    } catch {
      return iso;
    }
  }

  function escapeHtml(str) {
    if (str == null) return '';
    return String(str)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  async function api(path, options = {}) {
    const headers = { 'Content-Type': 'application/json', ...(options.headers || {}) };
    if (state.token) {
      headers['Authorization'] = `Bearer ${state.token}`;
    }
    const res = await fetch(path, { ...options, headers });
    let data = null;
    try {
      data = await res.json();
    } catch {
      data = null;
    }
    if (res.status === 401 && path !== '/api/auth/login') {
      logout();
      throw new Error('Sessao expirada. Faca login novamente.');
    }
    if (!res.ok) {
      const err = new Error(data?.message || `Erro HTTP ${res.status}`);
      err.status = res.status;
      err.payload = data;
      throw err;
    }
    return data;
  }

  function isPrivileged() {
    return state.user && (state.user.role === 'ROLE_ADMIN' || state.user.role === 'ROLE_OPERATOR');
  }

  function setSession(authData) {
    state.token = authData.token;
    state.user = {
      username: authData.username,
      displayName: authData.displayName,
      role: authData.role
    };
    localStorage.setItem('mnotiass_token', state.token);
    localStorage.setItem('mnotiass_user', JSON.stringify(state.user));
    renderShell();
    refreshAll();
    startPolling();
  }

  function logout() {
    state.token = null;
    state.user = null;
    localStorage.removeItem('mnotiass_token');
    localStorage.removeItem('mnotiass_user');
    stopPolling();
    renderShell();
  }

  function renderShell() {
    if (!state.token || !state.user) {
      $('login-view').classList.remove('hidden');
      $('app-view').classList.add('hidden');
      return;
    }
    $('login-view').classList.add('hidden');
    $('app-view').classList.remove('hidden');
    $('user-badge').textContent = `${state.user.username} (${state.user.role.replace('ROLE_', '')})`;
    $('dlq-perm-notice').classList.toggle('hidden', isPrivileged());
    $('sec-perm-notice').classList.toggle('hidden', isPrivileged());
    $('btn-reprocess-all').disabled = !isPrivileged();
  }

  function switchTab(tabName) {
    state.activeTab = tabName;
    document.querySelectorAll('.tab').forEach((btn) => {
      btn.classList.toggle('active', btn.dataset.tab === tabName);
    });
    ['queue', 'dlq', 'security'].forEach((t) => {
      $(`tab-${t}`).classList.toggle('hidden', t !== tabName);
    });
    if (tabName === 'queue') loadEvents();
    if (tabName === 'dlq') loadDlq();
    if (tabName === 'security') loadSecurity();
  }

  async function loadMetrics() {
    try {
      const m = await api('/api/metrics');
      $('broker-label').textContent = m.brokerName || 'Broker';
      $('m-total').textContent = m.totalNotifications ?? 0;
      $('m-queued').textContent = (m.queued ?? 0) + (m.processing ?? 0) + (m.reprocessing ?? 0);
      $('m-retrying').textContent = m.retrying ?? 0;
      $('m-delivered').textContent = m.delivered ?? 0;
      $('m-dlq').textContent = m.dlq ?? 0;
      $('dlq-tab-count').textContent = m.dlq ?? 0;

      const sec = m.securityCounters || {};
      const totalSec = Object.values(sec).reduce((acc, v) => acc + Number(v || 0), 0);
      $('m-sec').textContent = totalSec;

      $('sec-counters').innerHTML = [
        ['IDOR Bloqueados', sec.idorBlocked || 0],
        ['IDs Invalidos', sec.invalidIdProbes || 0],
        ['Rate Limit (429)', sec.rateLimitExceeded || 0],
        ['Payload Bomb (413)', sec.payloadTooLarge || 0],
        ['Falhas Auth', sec.authFailures || 0],
        ['Esc. Privilegio', sec.privilegeEscalationBlocked || 0]
      ].map(([label, val]) => `<div class="sec-item"><span>${label}</span><strong>${val}</strong></div>`).join('');
    } catch {
      // Silencioso durante polling
    }
  }

  async function loadEvents() {
    const statusFilter = $('filter-status').value;
    const qs = statusFilter ? `?status=${encodeURIComponent(statusFilter)}&size=30` : '?size=30';
    try {
      const page = await api(`/api/notifications${qs}`);
      const rows = page.content || [];
      const tbody = $('events-tbody');
      if (rows.length === 0) {
        tbody.innerHTML = '<tr><td colspan="8" class="empty-cell">Nenhum evento encontrado.</td></tr>';
        return;
      }
      tbody.innerHTML = rows.map((ev) => `
        <tr>
          <td class="mono" title="${escapeHtml(ev.id)}">${shortId(ev.id)}</td>
          <td class="mono">${escapeHtml(ev.channel)}</td>
          <td>${escapeHtml(ev.recipient)}</td>
          <td><span class="status-badge st-${escapeHtml(ev.status)}">${escapeHtml(ev.status)}</span></td>
          <td class="mono">${ev.attemptCount}/${ev.maxAttempts}${ev.reprocessCount > 0 ? ` (R:${ev.reprocessCount})` : ''}</td>
          <td class="mono muted">${escapeHtml(ev.ownerUsername)}</td>
          <td class="mono muted">${fmtTime(ev.createdAt)}</td>
          <td><button type="button" class="btn btn-sm btn-inspect" data-id="${escapeHtml(ev.id)}">Detalhes</button></td>
        </tr>
      `).join('');

      tbody.querySelectorAll('.btn-inspect').forEach((b) => {
        b.addEventListener('click', () => openDetail(b.dataset.id));
      });
    } catch (err) {
      showToast(err.message, 'error');
    }
  }

  async function loadDlq() {
    if (!isPrivileged()) {
      $('dlq-tbody').innerHTML = '<tr><td colspan="7" class="empty-cell">Requer perfil ADMIN ou OPERATOR.</td></tr>';
      return;
    }
    try {
      const page = await api('/api/dlq?size=50');
      const rows = page.content || [];
      const tbody = $('dlq-tbody');
      if (rows.length === 0) {
        tbody.innerHTML = '<tr><td colspan="7" class="empty-cell">DLQ vazia.</td></tr>';
        return;
      }
      tbody.innerHTML = rows.map((ev) => `
        <tr>
          <td class="mono" title="${escapeHtml(ev.id)}">${shortId(ev.id)}</td>
          <td class="mono">${escapeHtml(ev.channel)}</td>
          <td>${escapeHtml(ev.recipient)}</td>
          <td class="mono">${ev.attemptCount}/${ev.maxAttempts}</td>
          <td class="mono text-err">${escapeHtml(ev.lastError || '-')}</td>
          <td class="mono muted">${fmtTime(ev.deadLetteredAt)}</td>
          <td>
            <button type="button" class="btn btn-primary btn-sm btn-reprocess" data-id="${escapeHtml(ev.id)}">Reprocessar</button>
          </td>
        </tr>
      `).join('');

      tbody.querySelectorAll('.btn-reprocess').forEach((b) => {
        b.addEventListener('click', () => reprocessSingle(b.dataset.id));
      });
    } catch (err) {
      showToast(err.message, 'error');
    }
  }

  async function loadSecurity() {
    if (!isPrivileged()) {
      $('sec-tbody').innerHTML = '<tr><td colspan="7" class="empty-cell">Requer perfil ADMIN ou OPERATOR.</td></tr>';
      return;
    }
    try {
      const page = await api('/api/security/events?size=40');
      const rows = page.content || [];
      const tbody = $('sec-tbody');
      if (rows.length === 0) {
        tbody.innerHTML = '<tr><td colspan="7" class="empty-cell">Nenhum incidente registrado.</td></tr>';
        return;
      }
      tbody.innerHTML = rows.map((ev) => `
        <tr>
          <td class="mono muted">${fmtTime(ev.occurredAt)}</td>
          <td class="mono">${escapeHtml(ev.eventType)}</td>
          <td class="mono ${ev.severity === 'CRITICAL' || ev.severity === 'HIGH' ? 'text-err' : 'text-warn'}">${escapeHtml(ev.severity)}</td>
          <td class="mono">${escapeHtml(ev.actorUsername)}</td>
          <td class="mono muted">${escapeHtml(ev.sourceIp)}</td>
          <td class="mono">${escapeHtml(ev.targetResource)}</td>
          <td>${escapeHtml(ev.detail)}</td>
        </tr>
      `).join('');
    } catch (err) {
      showToast(err.message, 'error');
    }
  }

  async function openDetail(id) {
    try {
      const detail = await api(`/api/notifications/${encodeURIComponent(id)}`);
      const n = detail.notification;
      const attempts = detail.attempts || [];
      $('modal-body').innerHTML = `
        <div class="kv-grid">
          <span class="kv-label">UUID</span><span class="mono">${escapeHtml(n.id)}</span>
          <span class="kv-label">Status</span><span><span class="status-badge st-${escapeHtml(n.status)}">${escapeHtml(n.status)}</span></span>
          <span class="kv-label">Proprietario</span><span class="mono">${escapeHtml(n.ownerUsername)}</span>
          <span class="kv-label">Canal / Destino</span><span class="mono">${escapeHtml(n.channel)} &rarr; ${escapeHtml(n.recipient)}</span>
          <span class="kv-label">Assunto</span><span>${escapeHtml(n.subject)}</span>
          <span class="kv-label">Tentativas</span><span class="mono">${n.attemptCount} / ${n.maxAttempts} (reprocessado ${n.reprocessCount}x)</span>
          <span class="kv-label">Ultimo Erro</span><span class="mono text-err">${escapeHtml(n.lastError || '-')}</span>
        </div>
        <div class="kv-label" style="margin-bottom:4px;">Payload</div>
        <pre class="payload-box">${escapeHtml(n.payload)}</pre>
        <div class="kv-label" style="margin-bottom:6px;">Historico de Tentativas (${attempts.length})</div>
        <table>
          <thead>
            <tr><th>#</th><th>Resultado</th><th>Latencia</th><th>Horario</th><th>Erro</th></tr>
          </thead>
          <tbody>
            ${attempts.length === 0 ? '<tr><td colspan="5" class="empty-cell">Aguardando worker...</td></tr>' :
              attempts.map((a) => `
                <tr>
                  <td class="mono">${a.attemptNumber}</td>
                  <td class="mono ${a.success ? 'text-ok' : 'text-err'}">${a.success ? 'OK' : 'FALHA'}</td>
                  <td class="mono">${a.latencyMs} ms</td>
                  <td class="mono muted">${fmtTime(a.executedAt)}</td>
                  <td class="mono">${escapeHtml(a.errorMessage || '-')}</td>
                </tr>
              `).join('')}
          </tbody>
        </table>
      `;
      $('detail-modal').classList.remove('hidden');
    } catch (err) {
      showToast(err.message, 'error');
    }
  }

  async function reprocessSingle(id) {
    const clearSimulatedFailure = $('dlq-clear-sim').checked;
    try {
      await api(`/api/dlq/${encodeURIComponent(id)}/reprocess`, {
        method: 'POST',
        body: JSON.stringify({ clearSimulatedFailure })
      });
      showToast(`Evento ${shortId(id)} recolocado na fila principal para reprocessamento.`, 'ok');
      refreshAll();
    } catch (err) {
      showToast(err.message, 'error');
    }
  }

  async function reprocessAll() {
    const clearSimulatedFailure = $('dlq-clear-sim').checked;
    try {
      const res = await api('/api/dlq/reprocess-all', {
        method: 'POST',
        body: JSON.stringify({ clearSimulatedFailure })
      });
      showToast(`${res.reprocessedCount} evento(s) da DLQ reenviados para a fila.`, 'ok');
      refreshAll();
    } catch (err) {
      showToast(err.message, 'error');
    }
  }

  async function refreshAll() {
    if (!state.token) return;
    await loadMetrics();
    if (state.activeTab === 'queue') await loadEvents();
    if (state.activeTab === 'dlq') await loadDlq();
    if (state.activeTab === 'security') await loadSecurity();
  }

  function startPolling() {
    stopPolling();
    state.pollTimer = setInterval(() => {
      if ($('auto-refresh').checked && state.token) {
        refreshAll();
      }
    }, 3000);
  }

  function stopPolling() {
    if (state.pollTimer) {
      clearInterval(state.pollTimer);
      state.pollTimer = null;
    }
  }

  // Event bindings
  $('login-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    $('login-error').classList.add('hidden');
    try {
      const data = await api('/api/auth/login', {
        method: 'POST',
        body: JSON.stringify({
          username: $('login-user').value.trim(),
          password: $('login-pass').value
        })
      });
      setSession(data);
    } catch (err) {
      $('login-error').textContent = err.message;
      $('login-error').classList.remove('hidden');
    }
  });

  document.querySelectorAll('.quick-links .link-btn').forEach((btn) => {
    btn.addEventListener('click', () => {
      $('login-user').value = btn.dataset.user;
      $('login-pass').value = btn.dataset.pass;
    });
  });

  $('logout-btn').addEventListener('click', logout);

  document.querySelectorAll('.tab').forEach((btn) => {
    btn.addEventListener('click', () => switchTab(btn.dataset.tab));
  });

  $('filter-status').addEventListener('change', loadEvents);
  $('btn-refresh-list').addEventListener('click', refreshAll);
  $('btn-refresh-dlq').addEventListener('click', refreshAll);
  $('btn-refresh-sec').addEventListener('click', refreshAll);
  $('btn-reprocess-all').addEventListener('click', reprocessAll);
  $('modal-close').addEventListener('click', () => $('detail-modal').classList.add('hidden'));
  $('detail-modal').addEventListener('click', (e) => {
    if (e.target === $('detail-modal')) $('detail-modal').classList.add('hidden');
  });

  $('notify-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const idem = $('f-idempotency').value.trim();
    const body = {
      channel: $('f-channel').value,
      recipient: $('f-recipient').value.trim(),
      subject: $('f-subject').value.trim(),
      payload: $('f-payload').value,
      maxAttempts: parseInt($('f-max-attempts').value, 10) || 3,
      simulateFailures: parseInt($('f-failure-mode').value, 10) || 0,
      idempotencyKey: idem || null
    };
    try {
      const created = await api('/api/notifications', {
        method: 'POST',
        body: JSON.stringify(body)
      });
      $('f-idempotency').value = '';
      showToast(`Evento ${shortId(created.id)} enfileirado (${created.channel}).`, 'ok');
      refreshAll();
    } catch (err) {
      showToast(err.message, 'error');
    }
  });

  $('btn-batch-demo').addEventListener('click', async () => {
    const samples = [
      { channel: 'EMAIL', recipient: 'financeiro@empresa.com.br', subject: 'Nota fiscal emitida', payload: '{"nf": 1001}', simulateFailures: 0 },
      { channel: 'SMS', recipient: '+5511988881122', subject: 'Alerta de acesso', payload: 'Novo login detectado', simulateFailures: 0 },
      { channel: 'WEBHOOK', recipient: 'https://erp.interno.local/hook', subject: 'Atualizacao estoque', payload: '{"sku":"A-90","qty":12}', simulateFailures: 1 },
      { channel: 'PUSH', recipient: 'device-token-8821', subject: 'Entrega em rota', payload: 'Motorista saiu para entrega', simulateFailures: 2 },
      { channel: 'WEBHOOK', recipient: 'https://parceiro-offline.local/cb', subject: 'Webhook parceiro indisponivel', payload: '{"evento":"cobranca"}', simulateFailures: -1 },
      { channel: 'EMAIL', recipient: 'bounce@dominio-invalido.test', subject: 'Aviso de vencimento', payload: 'Boleto vence amanha', simulateFailures: 0 }
    ];
    try {
      await Promise.all(samples.map((s) => api('/api/notifications', { method: 'POST', body: JSON.stringify({ ...s, maxAttempts: 3 }) })));
      showToast('Lote misto de 6 eventos publicado (normais, retry e DLQ).', 'ok');
      refreshAll();
    } catch (err) {
      showToast(err.message, 'error');
    }
  });

  renderShell();
  if (state.token && state.user) {
    refreshAll();
    startPolling();
  }
})();
