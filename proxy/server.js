// My Assistant server (Render). Holds ALL API keys so the phone holds none. No dependencies (Node 18+).
//
// Routes (all except /health need  Authorization: Bearer <APP_TOKEN>):
//   POST /v1/messages                         -> Anthropic (Claude)
//   POST /openai/gemini/chat/completions      -> Google Gemini (OpenAI-compatible endpoint)
//   POST /openai/groq/chat/completions        -> Groq
//   POST /openai/openrouter/chat/completions  -> OpenRouter
//   ANY  /elevenlabs/v1/...                   -> ElevenLabs (voice clone, text-to-speech; audio is streamed)
//   GET  /status                              -> how many keys each provider has and which are resting
//   GET  /health                              -> {"ok":true}
//
// KEY POOLS. Give each provider as many keys as you like, in any of these environment variables:
//   GEMINI_API_KEYS      = key1,key2,key3,...   (commas, spaces or new lines between keys)
//   GEMINI_API_KEY_1, GEMINI_API_KEY_2, ...     (also accepted, can be mixed)
//   GROQ_API_KEYS, OPENROUTER_API_KEYS, ANTHROPIC_API_KEYS (or the old ANTHROPIC_API_KEY)
//   ELEVENLABS_API_KEY   (one key only: a cloned voice lives in one account, so keys cannot be swapped)
// The server uses one key until it hits a limit (429, daily quota, no credit) or is rejected (bad key),
// then moves to the next key and sends the SAME request again. The phone sends the whole conversation with
// every request, so nothing is lost when the key changes.
//
// Other settings:
//   APP_TOKEN          (required) long random string; the same value goes into the app's Settings
//   ALLOWED_MODELS     (optional) comma separated Claude model names; empty = any
//   MAX_TOKENS_CAP     (optional) upper limit for max_tokens, default 4096
//   RATE_PER_MINUTE    (optional) requests per minute per client IP, default 60
//   KEY_STRATEGY       (optional) "sticky" (default: stay on a key until its limit) or "round-robin"
//   PORT               set by Render

const http = require('http');
const crypto = require('crypto');
const { Readable } = require('stream');

const PORT = Number(process.env.PORT || 8080);
const APP_TOKEN = process.env.APP_TOKEN || '';
const ALLOWED_MODELS = (process.env.ALLOWED_MODELS || '').split(',').map((s) => s.trim()).filter(Boolean);
const MAX_TOKENS_CAP = Number(process.env.MAX_TOKENS_CAP || 4096);
const RATE_PER_MINUTE = Number(process.env.RATE_PER_MINUTE || 60);
const ROUND_ROBIN = (process.env.KEY_STRATEGY || '').toLowerCase() === 'round-robin';
const MAX_BODY_BYTES = 1024 * 1024; // chat requests
const MAX_UPLOAD_BYTES = 60 * 1024 * 1024; // voice samples
const TOTAL_BUDGET_MS = 80_000; // the app waits 90 s
const ATTEMPT_TIMEOUT_MS = 60_000;

const UPSTREAM = {
  anthropic: (process.env.ANTHROPIC_BASE_URL || 'https://api.anthropic.com').replace(/\/+$/, ''),
  gemini: (process.env.GEMINI_BASE_URL || 'https://generativelanguage.googleapis.com/v1beta/openai').replace(/\/+$/, ''),
  groq: (process.env.GROQ_BASE_URL || 'https://api.groq.com/openai/v1').replace(/\/+$/, ''),
  openrouter: (process.env.OPENROUTER_BASE_URL || 'https://openrouter.ai/api/v1').replace(/\/+$/, ''),
  elevenlabs: (process.env.ELEVENLABS_BASE_URL || 'https://api.elevenlabs.io').replace(/\/+$/, ''),
};

// ---------------------------------------------------------------- key pools

function readKeys(prefixes) {
  const found = [];
  for (const [name, value] of Object.entries(process.env)) {
    if (!value) continue;
    const ok = prefixes.some((p) => new RegExp(`^${p}_API_KEY(S|_\\d+)?$`).test(name));
    if (ok) found.push({ name, value });
  }
  // The list variables first (by name), then the numbered ones in numeric order.
  const rank = (n) => { const m = /_(\d+)$/.exec(n); return m ? [1, Number(m[1])] : [0, 0]; };
  found.sort((a, b) => {
    const [ga, na] = rank(a.name), [gb, nb] = rank(b.name);
    return ga - gb || na - nb || a.name.localeCompare(b.name);
  });
  const keys = [];
  for (const { value } of found) for (const k of value.split(/[\s,;]+/)) if (k && !keys.includes(k)) keys.push(k);
  return keys;
}

class KeyPool {
  constructor(name, keys) {
    this.name = name;
    this.cur = 0;
    this.keys = keys.map((key, i) => ({ key, label: `#${i + 1} …${key.slice(-4)}`, until: 0, reason: '', used: 0 }));
  }
  get size() { return this.keys.length; }
  /** Next key that is not resting and was not tried yet for this request, starting from the current one. */
  pick(tried) {
    const now = Date.now();
    for (let i = 0; i < this.keys.length; i++) {
      const entry = this.keys[(this.cur + i) % this.keys.length];
      if (entry.until > now || tried.has(entry)) continue;
      return entry;
    }
    return null;
  }
  success(entry) {
    entry.used += 1;
    const idx = this.keys.indexOf(entry);
    this.cur = ROUND_ROBIN ? (idx + 1) % this.keys.length : idx;
  }
  rest(entry, ms, reason) {
    entry.until = Date.now() + ms;
    entry.reason = reason;
    if (this.keys[this.cur] === entry) this.cur = (this.cur + 1) % this.keys.length;
    console.log(`[${this.name}] key ${entry.label} resting ${Math.round(ms / 1000)}s: ${reason}`);
  }
  /** Seconds until some key is usable again (0 if one is usable now). */
  waitSeconds() {
    const now = Date.now();
    const soonest = Math.min(...this.keys.map((k) => k.until));
    return Math.max(0, Math.ceil((soonest - now) / 1000));
  }
  summary() {
    const now = Date.now();
    return {
      keys: this.keys.length,
      ready: this.keys.filter((k) => k.until <= now).length,
      resting: this.keys.filter((k) => k.until > now).map((k) => ({ key: k.label, seconds: Math.ceil((k.until - now) / 1000), why: k.reason })),
      current: this.keys.length ? this.keys[this.cur].label : null,
    };
  }
}

const pools = {
  anthropic: new KeyPool('claude', readKeys(['ANTHROPIC'])),
  gemini: new KeyPool('gemini', readKeys(['GEMINI', 'GOOGLE'])),
  groq: new KeyPool('groq', readKeys(['GROQ'])),
  openrouter: new KeyPool('openrouter', readKeys(['OPENROUTER'])),
  elevenlabs: new KeyPool('elevenlabs', readKeys(['ELEVENLABS']).slice(0, 1)),
};

if (!APP_TOKEN) {
  console.error('APP_TOKEN must be set.');
  process.exit(1);
}
if (APP_TOKEN.length < 24) {
  console.error('APP_TOKEN is too short. Use at least 24 random characters.');
  process.exit(1);
}
if (Object.values(pools).every((p) => p.size === 0)) {
  console.error('No API keys found. Set at least one of GEMINI_API_KEYS, GROQ_API_KEYS, OPENROUTER_API_KEYS, ANTHROPIC_API_KEY, ELEVENLABS_API_KEY.');
  process.exit(1);
}
for (const [name, pool] of Object.entries(pools)) console.log(`${name}: ${pool.size} key(s)`);

// What an upstream answer means for the key that was used.
//   ok      -> done
//   limited -> this key is out of quota for a while: rest it, try the next key with the same request
//   dead    -> this key is rejected: rest it for a long time, try the next key
//   server  -> upstream trouble, not the key's fault: try once more, then give up so the phone can use another provider
//   client  -> the request itself is wrong: every key would fail the same way, so return it to the phone unchanged
function classify(status, text, headers) {
  if (status >= 200 && status < 300) return { kind: 'ok' };
  const t = (text || '').toLowerCase();
  if (status === 429) {
    const daily = /per ?day|perday|per_day|daily|\btpd\b/.test(t);
    let ms = 60_000;
    const retryAfter = Number(headers.get('retry-after'));
    const delay = /"retrydelay"\s*:\s*"(\d+(?:\.\d+)?)s"/.exec(t);
    if (daily) ms = 6 * 3600_000;
    else if (retryAfter > 0) ms = retryAfter * 1000;
    else if (delay) ms = Number(delay[1]) * 1000;
    return { kind: 'limited', ms: Math.min(Math.max(ms, 5_000), 24 * 3600_000), reason: daily ? 'daily quota used' : 'rate limit' };
  }
  if (status === 402 || (status === 400 && /credit balance|insufficient (credit|quota|funds)/.test(t))) {
    return { kind: 'limited', ms: 3600_000, reason: 'no credit / quota' };
  }
  if (status === 401 || status === 403 || (status === 400 && /api_key_invalid|api key not valid|api key expired|invalid api key|invalid x-api-key/.test(t))) {
    return { kind: 'dead', ms: 12 * 3600_000, reason: `rejected (HTTP ${status})` };
  }
  if (status >= 500 || status === 408 || status === 529) return { kind: 'server', ms: 5_000, reason: `upstream error ${status}` };
  return { kind: 'client' };
}

/**
 * Sends one request to an upstream service, switching keys when needed.
 * build(key) -> { url, headers, body }. Returns { status, headers, text } or { status, headers, stream } on success.
 */
async function callWithPool(pool, build, { stream = false } = {}) {
  const tried = new Set();
  const started = Date.now();
  let serverErrors = 0;
  let last = null;
  while (Date.now() - started < TOTAL_BUDGET_MS) {
    const entry = pool.pick(tried);
    if (!entry) break;
    tried.add(entry);
    const { url, headers, body, method = 'POST' } = build(entry.key);
    const controller = new AbortController();
    const remaining = TOTAL_BUDGET_MS - (Date.now() - started);
    const timer = setTimeout(() => controller.abort(), Math.min(ATTEMPT_TIMEOUT_MS, Math.max(remaining, 1000)));
    let upstream;
    try {
      upstream = await fetch(url, { method, headers, body, signal: controller.signal });
    } catch (e) {
      clearTimeout(timer);
      pool.rest(entry, 5_000, e.name === 'AbortError' ? 'timed out' : 'network error');
      last = { status: 504, headers: new Headers(), text: JSON.stringify({ error: { message: e.name === 'AbortError' ? 'Upstream timed out' : 'Upstream request failed' } }) };
      if (++serverErrors >= 2) return last;
      continue;
    }
    if (upstream.ok && stream) {
      // Audio: pass the body on as it arrives. The timer only guards the wait for the first byte.
      clearTimeout(timer);
      pool.success(entry);
      return { status: upstream.status, headers: upstream.headers, stream: upstream.body };
    }
    let text;
    try {
      text = await upstream.text();
    } catch (e) {
      clearTimeout(timer);
      pool.rest(entry, 5_000, 'body read failed');
      last = { status: 504, headers: new Headers(), text: JSON.stringify({ error: { message: 'Upstream request failed' } }) };
      if (++serverErrors >= 2) return last;
      continue;
    }
    clearTimeout(timer);
    const verdict = classify(upstream.status, text, upstream.headers);
    last = { status: upstream.status, headers: upstream.headers, text };
    if (verdict.kind === 'ok') {
      pool.success(entry);
      return last;
    }
    if (verdict.kind === 'client') return last; // the same request would fail on every key
    pool.rest(entry, verdict.ms, verdict.reason);
    if (verdict.kind === 'server' && ++serverErrors >= 2) return last;
  }
  const wait = pool.waitSeconds();
  if (pool.size === 0) {
    return { status: 503, headers: new Headers(), text: JSON.stringify({ error: { message: 'No key is set on the server for this service' } }) };
  }
  // Every key is resting: tell the phone to use another provider (it treats 429 as "limit reached").
  const headers = new Headers({ 'retry-after': String(wait || 60) });
  return {
    status: 429,
    headers,
    text: JSON.stringify({ error: { message: `All ${pool.size} key(s) are at their limit. Next one is ready in about ${wait || 60}s.` } }),
  };
}

// ---------------------------------------------------------------- http helpers

const tokenHash = crypto.createHash('sha256').update(APP_TOKEN).digest();

function tokenOk(header) {
  const match = /^Bearer (.+)$/.exec(header || '');
  if (!match) return false;
  const given = crypto.createHash('sha256').update(match[1]).digest();
  return crypto.timingSafeEqual(given, tokenHash);
}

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

function send(res, status, body, extraHeaders = {}) {
  const text = typeof body === 'string' ? body : JSON.stringify(body);
  res.writeHead(status, { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(text), ...extraHeaders });
  res.end(text);
}

function sendResult(res, r) {
  const extra = {};
  const retryAfter = r.headers && r.headers.get && r.headers.get('retry-after');
  if (retryAfter) extra['Retry-After'] = retryAfter;
  send(res, r.status, r.text, extra);
}

function readBody(req, limit) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    req.on('data', (chunk) => {
      size += chunk.length;
      if (size > limit) {
        reject(Object.assign(new Error('Body too large'), { status: 413 }));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => resolve(Buffer.concat(chunks)));
    req.on('error', reject);
  });
}

async function readJson(req, res) {
  let payload;
  try {
    payload = JSON.parse((await readBody(req, MAX_BODY_BYTES)).toString('utf8'));
  } catch (e) {
    send(res, e.status || 400, { error: { message: e.status === 413 ? 'Body too large' : 'Invalid JSON' } });
    return null;
  }
  if (typeof payload !== 'object' || payload === null || Array.isArray(payload)) {
    send(res, 400, { error: { message: 'Body must be a JSON object' } });
    return null;
  }
  if (payload.stream) {
    send(res, 400, { error: { message: 'Streaming is not supported by this server' } });
    return null;
  }
  for (const field of ['max_tokens', 'max_completion_tokens']) {
    if (typeof payload[field] === 'number' && payload[field] > MAX_TOKENS_CAP) payload[field] = MAX_TOKENS_CAP;
  }
  return payload;
}

// ---------------------------------------------------------------- routes

async function handleClaude(req, res) {
  const payload = await readJson(req, res);
  if (!payload) return;
  if (ALLOWED_MODELS.length && !ALLOWED_MODELS.includes(payload.model)) {
    return send(res, 400, { error: { message: `Model not allowed: ${payload.model}` } });
  }
  const version = req.headers['anthropic-version'] || '2023-06-01';
  const body = JSON.stringify(payload);
  const r = await callWithPool(pools.anthropic, (key) => ({
    url: `${UPSTREAM.anthropic}/v1/messages`,
    headers: { 'content-type': 'application/json', 'x-api-key': key, 'anthropic-version': version },
    body,
  }));
  sendResult(res, r);
}

async function handleOpenAiFormat(provider, req, res) {
  const payload = await readJson(req, res);
  if (!payload) return;
  const body = JSON.stringify(payload);
  const r = await callWithPool(pools[provider], (key) => ({
    url: `${UPSTREAM[provider]}/chat/completions`,
    headers: { 'content-type': 'application/json', authorization: `Bearer ${key}` },
    body,
  }));
  sendResult(res, r);
}

// Only the ElevenLabs calls the app makes are allowed through.
const ELEVEN_ALLOWED = [
  { method: 'POST', re: /^\/v1\/voices\/add$/, upload: true },
  { method: 'DELETE', re: /^\/v1\/voices\/[A-Za-z0-9_-]+$/ },
  { method: 'POST', re: /^\/v1\/text-to-speech\/[A-Za-z0-9_-]+\/stream$/, stream: true },
];

async function handleEleven(req, res, path, query) {
  const rule = ELEVEN_ALLOWED.find((r) => r.method === req.method && r.re.test(path));
  if (!rule) return send(res, 404, { error: { message: 'Not found' } });
  let body;
  try {
    body = await readBody(req, rule.upload ? MAX_UPLOAD_BYTES : MAX_BODY_BYTES);
  } catch (e) {
    return send(res, e.status || 400, { error: { message: 'Body too large' } });
  }
  const contentType = req.headers['content-type'];
  const r = await callWithPoolMethod(req.method, pools.elevenlabs, (key) => ({
    url: `${UPSTREAM.elevenlabs}${path}${query}`,
    headers: { ...(contentType ? { 'content-type': contentType } : {}), 'xi-api-key': key },
    body: req.method === 'DELETE' ? undefined : body,
  }), { stream: !!rule.stream });
  if (r.stream) {
    res.writeHead(r.status, { 'Content-Type': r.headers.get('content-type') || 'application/octet-stream' });
    const out = Readable.fromWeb(r.stream);
    out.on('error', () => res.destroy());
    res.on('close', () => out.destroy());
    return out.pipe(res);
  }
  sendResult(res, r);
}

// Same as callWithPool with the request method added (voice delete is not a POST).
function callWithPoolMethod(method, pool, build, opts) {
  return callWithPool(pool, (key) => ({ ...build(key), method }), opts);
}

const server = http.createServer(async (req, res) => {
  try {
    const [path, queryRaw] = (req.url || '').split('?');
    const query = queryRaw ? `?${queryRaw}` : '';

    if (req.method === 'GET' && (path === '/' || path === '/health')) return send(res, 200, { ok: true });

    const ip = (req.headers['x-forwarded-for'] || req.socket.remoteAddress || 'unknown').toString().split(',')[0].trim();
    if (!tokenOk(req.headers['authorization'])) return send(res, 401, { error: { message: 'Bad or missing token' } });
    if (limited(ip)) return send(res, 429, { error: { message: 'Too many requests, slow down' } });

    if (req.method === 'GET' && path === '/status') {
      const out = {};
      for (const [name, pool] of Object.entries(pools)) out[name] = pool.summary();
      return send(res, 200, out);
    }
    if (req.method === 'POST' && path === '/v1/messages') return await handleClaude(req, res);
    const m = /^\/openai\/(gemini|groq|openrouter)\/chat\/completions$/.exec(path);
    if (req.method === 'POST' && m) return await handleOpenAiFormat(m[1], req, res);
    const e = /^\/elevenlabs(\/.*)$/.exec(path);
    if (e) return await handleEleven(req, res, e[1], query);

    return send(res, 404, { error: { message: 'Not found' } });
  } catch (err) {
    console.error('Unhandled error:', err && err.message);
    if (!res.headersSent) send(res, 500, { error: { message: 'Server error' } });
    else res.destroy();
  }
});

server.listen(PORT, () => console.log(`Server listening on ${PORT}`));
