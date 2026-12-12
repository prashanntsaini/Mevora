// Tiny Claude proxy for My Assistant. No dependencies (Node 18+).
// The phone sends its Messages API request here with a shared token; this server adds the real
// Anthropic key and forwards it, so the key never lives inside the APK.
//
// Environment variables:
//   ANTHROPIC_API_KEY  (required) your Anthropic key
//   APP_TOKEN          (required) long random string; the same value goes into the app's Settings
//   ALLOWED_MODELS     (optional) comma separated model names; empty = any model
//   MAX_TOKENS_CAP     (optional) upper limit for max_tokens, default 4096
//   RATE_PER_MINUTE    (optional) requests per minute per client IP, default 60
//   ANTHROPIC_BASE_URL (optional) default https://api.anthropic.com (used for tests)
//   PORT               set by Render

const http = require('http');
const crypto = require('crypto');

const PORT = Number(process.env.PORT || 8080);
const API_KEY = process.env.ANTHROPIC_API_KEY || '';
const APP_TOKEN = process.env.APP_TOKEN || '';
const BASE_URL = (process.env.ANTHROPIC_BASE_URL || 'https://api.anthropic.com').replace(/\/+$/, '');
const ALLOWED_MODELS = (process.env.ALLOWED_MODELS || '').split(',').map((s) => s.trim()).filter(Boolean);
const MAX_TOKENS_CAP = Number(process.env.MAX_TOKENS_CAP || 4096);
const RATE_PER_MINUTE = Number(process.env.RATE_PER_MINUTE || 60);
const MAX_BODY_BYTES = 1024 * 1024;
const UPSTREAM_TIMEOUT_MS = 85_000;

if (!API_KEY || !APP_TOKEN) {
  console.error('ANTHROPIC_API_KEY and APP_TOKEN must be set.');
  process.exit(1);
}
if (APP_TOKEN.length < 24) {
  console.error('APP_TOKEN is too short. Use at least 24 random characters.');
  process.exit(1);
}

const tokenHash = crypto.createHash('sha256').update(APP_TOKEN).digest();

function tokenOk(header) {
  const match = /^Bearer (.+)$/.exec(header || '');
  if (!match) return false;
  const given = crypto.createHash('sha256').update(match[1]).digest();
  return crypto.timingSafeEqual(given, tokenHash);
}

// Very small fixed-window rate limit per client IP.
const hits = new Map();
function limited(ip) {
  const minute = Math.floor(Date.now() / 60_000);
  const entry = hits.get(ip);
  if (!entry || entry.minute !== minute) {
    hits.set(ip, { minute, count: 1 });
    return false;
  }
  entry.count += 1;
  return entry.count > RATE_PER_MINUTE;
}
setInterval(() => {
  const minute = Math.floor(Date.now() / 60_000);
  for (const [ip, entry] of hits) if (entry.minute !== minute) hits.delete(ip);
}, 60_000).unref();

function send(res, status, body) {
  const text = typeof body === 'string' ? body : JSON.stringify(body);
  res.writeHead(status, { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(text) });
  res.end(text);
}

function readBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    req.on('data', (chunk) => {
      size += chunk.length;
      if (size > MAX_BODY_BYTES) {
        reject(Object.assign(new Error('Body too large'), { status: 413 }));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')));
    req.on('error', reject);
  });
}

const server = http.createServer(async (req, res) => {
  const url = (req.url || '').split('?')[0];

  if (req.method === 'GET' && (url === '/' || url === '/health')) {
    return send(res, 200, { ok: true });
  }
  if (req.method !== 'POST' || url !== '/v1/messages') {
    return send(res, 404, { error: { message: 'Not found' } });
  }

  const ip = (req.headers['x-forwarded-for'] || req.socket.remoteAddress || 'unknown').toString().split(',')[0].trim();
  if (!tokenOk(req.headers['authorization'])) {
    return send(res, 401, { error: { message: 'Bad or missing token' } });
  }
  if (limited(ip)) {
    return send(res, 429, { error: { message: 'Too many requests, slow down' } });
  }

  let payload;
  try {
    payload = JSON.parse(await readBody(req));
  } catch (e) {
    return send(res, e.status || 400, { error: { message: e.status === 413 ? 'Body too large' : 'Invalid JSON' } });
  }
  if (typeof payload !== 'object' || payload === null || Array.isArray(payload)) {
    return send(res, 400, { error: { message: 'Body must be a JSON object' } });
  }
  if (payload.stream) {
    return send(res, 400, { error: { message: 'Streaming is not supported by this proxy' } });
  }
  if (ALLOWED_MODELS.length && !ALLOWED_MODELS.includes(payload.model)) {
    return send(res, 400, { error: { message: `Model not allowed: ${payload.model}` } });
  }
  if (typeof payload.max_tokens === 'number' && payload.max_tokens > MAX_TOKENS_CAP) {
    payload.max_tokens = MAX_TOKENS_CAP;
  }

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), UPSTREAM_TIMEOUT_MS);
  res.on('close', () => controller.abort());
  try {
    const upstream = await fetch(`${BASE_URL}/v1/messages`, {
      method: 'POST',
      headers: {
        'content-type': 'application/json',
        'x-api-key': API_KEY,
        'anthropic-version': req.headers['anthropic-version'] || '2023-06-01',
      },
      body: JSON.stringify(payload),
      signal: controller.signal,
    });
    const text = await upstream.text();
    // Pass Anthropic's status and body through, so the app shows the real error message.
    send(res, upstream.status, text);
  } catch (e) {
    if (!res.writableEnded) {
      send(res, 504, { error: { message: e.name === 'AbortError' ? 'Upstream timed out' : 'Upstream request failed' } });
    }
  } finally {
    clearTimeout(timer);
  }
});

server.listen(PORT, () => console.log(`Proxy listening on ${PORT}`));
