// My Assistant server (Render). Holds ALL API keys so the phone holds none. No dependencies (Node 18+).
//
// Routes (all except /health need  Authorization: Bearer <APP_TOKEN>):
//   POST /v1/messages                         -> Anthropic (Claude)
//   POST /openai/gemini/chat/completions      -> Google Gemini (OpenAI-compatible endpoint)
//   POST /openai/groq/chat/completions        -> Groq
//   POST /openai/openrouter/chat/completions  -> OpenRouter
//   ANY  /elevenlabs/v1/...                   -> ElevenLabs (voice clone, text-to-speech; audio is streamed)
//   GET  /status                              -> (owner) how many keys each provider has and which are resting
//   GET  /me                                  -> the caller's name, daily limit and what is left
//   POST /admin/users                         -> (owner) make a personal token for one user
//   GET  /admin/usage                         -> (owner) who used how much today
//   POST /admin/revoke                        -> (owner) block one user at once
//   GET  /health                              -> {"ok":true}
//
// WHO MAY CALL. APP_TOKEN is the owner's token: no daily limit, may use Claude and voice, may use /admin.
// Every other person gets a personal token (see make-token.js or POST /admin/users) with its own daily limit.
// A personal token may use Claude (paid) or voice only if it was made with those switched on.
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
//   RATE_PER_MINUTE    (optional) requests per minute per client IP, default 120
//   DEFAULT_DAILY_LIMIT(optional) AI requests per day for a personal token made without a limit, default 100
//                      (one spoken command uses about 1 to 4 requests)
//   RATE_PER_USER      (optional) requests per minute per user, default 20
//   DAY_OFFSET_MINUTES (optional) when the day changes, minutes after UTC midnight, default 330 (India)
//   REVOKED_USERS      (optional) user ids to block for good, comma separated (ids are shown when a token is made)
//   USER_TOKEN_SECRET  (optional) secret for signing personal tokens; default is derived from APP_TOKEN
//   KEY_STRATEGY       (optional) "sticky" (default: stay on a key until its limit) or "round-robin"
//   PORT               set by Render

const http = require('http');
const crypto = require('crypto');
const { Readable } = require('stream');
const tokens = require('./tokens');

const PORT = Number(process.env.PORT || 8080);
const APP_TOKEN = process.env.APP_TOKEN || '';
const ALLOWED_MODELS = (process.env.ALLOWED_MODELS || '').split(',').map((s) => s.trim()).filter(Boolean);
const MAX_TOKENS_CAP = Number(process.env.MAX_TOKENS_CAP || 8192);
const RATE_PER_MINUTE = Number(process.env.RATE_PER_MINUTE || 120);
const DEFAULT_DAILY_LIMIT = Number(process.env.DEFAULT_DAILY_LIMIT || 100);
const RATE_PER_USER = Number(process.env.RATE_PER_USER || 20);
const DAY_OFFSET_MINUTES = Number(process.env.DAY_OFFSET_MINUTES || 330);
const ROUND_ROBIN = (process.env.KEY_STRATEGY || '').toLowerCase() === 'round-robin';
const MAX_BODY_BYTES = 1024 * 1024; // chat requests
const MAX_UPLOAD_BYTES = 60 * 1024 * 1024; // voice samples
const TOTAL_BUDGET_MS = 170_000; // the app waits 180 s
const ATTEMPT_TIMEOUT_MS = 150_000;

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

// ---------------------------------------------------------------- who is calling, limits

const USER_SECRET = tokens.secretFor(APP_TOKEN);
const revoked = new Set((process.env.REVOKED_USERS || '').split(/[\s,;]+/).filter(Boolean));
const usage = new Map(); // user id -> { name, day, used, total, minute, mcount, limit }
const dayNow = () => Math.floor((Date.now() + DAY_OFFSET_MINUTES * 60_000) / 86_400_000);
const secondsToNextDay = () => Math.max(60, Math.ceil(((dayNow() + 1) * 86_400_000 - (Date.now() + DAY_OFFSET_MINUTES * 60_000)) / 1000));

/** { admin } for the owner, { user } for a personal token, { blocked } for a revoked one, null for anything else. */
function identify(req) {
  const header = req.headers['authorization'] || '';
  const m = /^Bearer (.+)$/.exec(header);
  if (!m) return null;
  if (tokenOk(header)) return { admin: true, id: 'owner', name: 'owner' };
  const payload = tokens.verifyUserToken(USER_SECRET, m[1]);
  if (!payload) return null;
  if (revoked.has(payload.i)) return { blocked: true };
  return { user: payload, id: payload.i, name: payload.n };
}

function limitOf(who) {
  return who.admin ? 0 : who.user.l || DEFAULT_DAILY_LIMIT;
}

function usageEntry(who) {
  const day = dayNow();
  const minute = Math.floor(Date.now() / 60_000);
  let u = usage.get(who.id);
  if (!u) {
    u = { name: who.name, day, used: 0, total: 0, minute, mcount: 0 };
    usage.set(who.id, u);
  }
  if (u.day !== day) { u.day = day; u.used = 0; }
  if (u.minute !== minute) { u.minute = minute; u.mcount = 0; }
  u.limit = limitOf(who);
  return u;
}

/** Counts one request for this caller. Returns null when allowed, or { status, message, retry } when not. */
function charge(who) {
  const u = usageEntry(who);
  if (!who.admin) {
    if (u.mcount >= RATE_PER_USER) {
      return { status: 429, message: 'Too many requests. Wait a moment and try again.', retry: 30 };
    }
    if (u.used >= u.limit) {
      return { status: 429, message: `Today’s limit (${u.limit} requests) is used up. Try again tomorrow.`, retry: secondsToNextDay() };
    }
  }
  u.used += 1;
  u.mcount += 1;
  u.total += 1;
  return null;
}

// Too many wrong tokens from one address: slow the guessing down.
const fails = new Map();
function failedTooOften(ip) {
  const minute = Math.floor(Date.now() / 60_000);
  const e = fails.get(ip);
  return !!e && e.minute === minute && e.count >= 20;
}
function noteFail(ip) {
  const minute = Math.floor(Date.now() / 60_000);
  const e = fails.get(ip);
  if (!e || e.minute !== minute) fails.set(ip, { minute, count: 1 });
  else e.count += 1;
}
setInterval(() => {
  const minute = Math.floor(Date.now() / 60_000);
  for (const [ip, e] of fails) if (e.minute !== minute) fails.delete(ip);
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

function denied(res, blockedInfo) {
  send(res, blockedInfo.status, { error: { message: blockedInfo.message } }, blockedInfo.retry ? { 'Retry-After': String(blockedInfo.retry) } : {});
}

async function readSmallJson(req) {
  try {
    const value = JSON.parse((await readBody(req, 16 * 1024)).toString('utf8') || '{}');
    return value && typeof value === 'object' && !Array.isArray(value) ? value : {};
  } catch (e) {
    return null;
  }
}

async function handleAdmin(req, res, path) {
  if (req.method === 'POST' && path === '/admin/users') {
    const b = await readSmallJson(req);
    if (!b) return send(res, 400, { error: { message: 'Invalid JSON' } });
    const { token, payload } = tokens.makeUserToken(USER_SECRET, {
      name: b.name, limit: Number(b.daily_limit), voice: !!b.voice, claude: !!b.claude, days: Number(b.days) || 0,
    });
    return send(res, 200, {
      token, id: payload.i, name: payload.n, daily_limit: payload.l || DEFAULT_DAILY_LIMIT,
      claude: !!payload.c, voice: !!payload.v, expires: payload.e ? new Date(payload.e * 1000).toISOString() : null,
    });
  }
  if (req.method === 'GET' && path === '/admin/usage') {
    const day = dayNow();
    const users = [...usage.entries()].map(([id, u]) => ({
      id, name: u.name, used_today: u.day === day ? u.used : 0, total_since_start: u.total, daily_limit: u.limit || null, blocked: revoked.has(id),
    }));
    return send(res, 200, { day_offset_minutes: DAY_OFFSET_MINUTES, users, revoked: [...revoked] });
  }
  if (req.method === 'POST' && path === '/admin/revoke') {
    const b = await readSmallJson(req);
    if (!b || typeof b.id !== 'string' || !b.id) return send(res, 400, { error: { message: 'Send {"id":"..."}' } });
    revoked.add(b.id);
    return send(res, 200, { revoked: [...revoked], note: 'Add these ids to REVOKED_USERS in Render to keep them blocked after a restart.' });
  }
  return send(res, 404, { error: { message: 'Not found' } });
}

const server = http.createServer(async (req, res) => {
  try {
    const [path, queryRaw] = (req.url || '').split('?');
    const query = queryRaw ? `?${queryRaw}` : '';

    if (req.method === 'GET' && (path === '/' || path === '/health')) return send(res, 200, { ok: true });

    const ip = (req.headers['x-forwarded-for'] || req.socket.remoteAddress || 'unknown').toString().split(',')[0].trim();
    if (failedTooOften(ip)) return send(res, 429, { error: { message: 'Too many wrong attempts. Wait one minute.' } }, { 'Retry-After': '60' });
    if (limited(ip)) return send(res, 429, { error: { message: 'Too many requests, slow down' } });

    const who = identify(req);
    if (!who) {
      noteFail(ip);
      return send(res, 401, { error: { message: 'The token is wrong or empty. Enter your token in the app under Settings > Server.' } });
    }
    if (who.blocked) return send(res, 403, { error: { message: 'Your access has been blocked.' } });

    if (req.method === 'GET' && path === '/me') {
      const u = usageEntry(who);
      return send(res, 200, {
        name: who.name, admin: !!who.admin, daily_limit: who.admin ? null : u.limit, used_today: u.used,
        remaining_today: who.admin ? null : Math.max(0, u.limit - u.used), claude: !!(who.admin || who.user.c), voice: !!(who.admin || who.user.v),
      });
    }
    if (path.startsWith('/admin/') || path === '/status') {
      if (!who.admin) return send(res, 403, { error: { message: 'Owner only.' } });
      if (req.method === 'GET' && path === '/status') {
        const out = {};
        for (const [name, pool] of Object.entries(pools)) out[name] = pool.summary();
        return send(res, 200, out);
      }
      return await handleAdmin(req, res, path);
    }

    if (req.method === 'POST' && path === '/v1/messages') {
      if (!who.admin && !who.user.c) return send(res, 403, { error: { message: 'Claude (paid) is not enabled for your token.' } });
      const no = charge(who);
      if (no) return denied(res, no);
      return await handleClaude(req, res);
    }
    const m = /^\/openai\/(gemini|groq|openrouter)\/chat\/completions$/.exec(path);
    if (req.method === 'POST' && m) {
      const no = charge(who);
      if (no) return denied(res, no);
      return await handleOpenAiFormat(m[1], req, res);
    }
    const e = /^\/elevenlabs(\/.*)$/.exec(path);
    if (e) {
      if (!who.admin && !who.user.v) return send(res, 403, { error: { message: 'Voice is not enabled for your token.' } });
      const no = charge(who);
      if (no) return denied(res, no);
      return await handleEleven(req, res, e[1], query);
    }

    return send(res, 404, { error: { message: 'Not found' } });
  } catch (err) {
    console.error('Unhandled error:', err && err.message);
    if (!res.headersSent) send(res, 500, { error: { message: 'Server error' } });
    else res.destroy();
  }
});

server.listen(PORT, () => console.log(`Server listening on ${PORT}`));
