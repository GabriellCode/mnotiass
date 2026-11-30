const express = require('express');
const http = require('node:http');
const https = require('node:https');
const path = require('node:path');

const app = express();
const PORT = parseInt(process.env.PORT || '3000', 10);
const BACKEND_URL = (process.env.BACKEND_URL || 'http://127.0.0.1:8080').replace(/\/+$/, '');
const parsedBackend = new URL(BACKEND_URL);
const isHttps = parsedBackend.protocol === 'https:';
const transport = isHttps ? https : http;

app.disable('x-powered-by');
app.use(express.raw({ type: '*/*', limit: '512kb' }));

// Proxy HTTP/HTTPS transparente para o backend Spring Boot
app.all('/api/*', (req, res) => {
  const headers = {};
  for (const [k, v] of Object.entries(req.headers)) {
    const lower = k.toLowerCase();
    if (lower === 'host' || lower === 'connection') continue;
    headers[k] = v;
  }

  const hasBody = req.method !== 'GET' && req.method !== 'HEAD' && Buffer.isBuffer(req.body) && req.body.length > 0;
  if (hasBody) {
    headers['content-length'] = Buffer.byteLength(req.body);
  } else {
    delete headers['content-length'];
  }

  const proxyReq = transport.request(
    {
      hostname: parsedBackend.hostname,
      port: parsedBackend.port || (isHttps ? 443 : 80),
      path: req.originalUrl,
      method: req.method,
      headers,
      timeout: 15000,
    },
    (upstreamRes) => {
      res.status(upstreamRes.statusCode || 502);
      for (const [key, value] of Object.entries(upstreamRes.headers)) {
        const lower = key.toLowerCase();
        if (lower === 'transfer-encoding' || lower === 'connection') continue;
        if (value !== undefined) res.setHeader(key, value);
      }
      upstreamRes.pipe(res);
    }
  );

  proxyReq.on('timeout', () => {
    proxyReq.destroy(new Error('Upstream timeout'));
  });

  proxyReq.on('error', (err) => {
    if (!res.headersSent) {
      res.status(502).json({
        error: 'BAD_GATEWAY',
        message: `Nao foi possivel conectar ao backend (${BACKEND_URL}): ${err.message}`,
      });
    }
  });

  if (hasBody) {
    proxyReq.write(req.body);
  }
  proxyReq.end();
});

app.get('/health', (_req, res) => {
  res.json({ status: 'UP', backend: BACKEND_URL });
});

app.use(express.static(path.join(__dirname, 'public')));

app.get('*', (_req, res) => {
  res.sendFile(path.join(__dirname, 'public', 'index.html'));
});

app.listen(PORT, '0.0.0.0', () => {
  console.log(`[mnotiass-frontend] Listening on http://0.0.0.0:${PORT} -> backend ${BACKEND_URL}`);
});
