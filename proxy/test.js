// Local self-test: starts a fake upstream for every service, starts the server against it, checks the behaviour.
const { spawn } = require('child_process');
const http = require('http');
const assert = require('assert');

const seen = []; // every request the fake upstream received: { path, key, body }
const fake = http.createServer((req, res) => {
  const chunks = [];
  req.on('data', (c) => chunks.push(c));
  req.on('end', () => {
    const raw = Buffer.concat(chunks);
    const key = req.headers['x-api-key'] || req.headers['xi-api-key'] || (req.headers['authorization'] || '').replace('Bearer ', '');
    seen.push({ path: req.url, key, body: raw.toString('utf8'), method: req.method });
    const reply = (status, obj, headers = {}) => {
      res.writeHead(status, { 'content-type': 'application/json', ...headers });
      res.end(JSON.stringify(obj));
    };
    if (req.url.startsWith('/el/v1/text-to-speech/')) {
      res.writeHead(200, { 'content-type': 'audio/pcm' });
      res.write(Buffer.from([1, 2, 3, 4]));
      return setTimeout(() => res.end(Buffer.from([5, 6])), 50);
    }
    if (req.url.startsWith('/el/')) {
      if (key === 'eleven-bad') return reply(401, { detail: { status: 'invalid_api_key' } });
      return reply(200, { voice_id: 'v123', got: raw.length });
    }
    // Gemini pool behaviours, by key
    if (key === 'g-daily') return reply(429, { error: { message: 'Quota exceeded: GenerateRequestsPerDayPerProjectPerModel' } });
    if (key === 'g-invalid') return reply(400, { error: { message: 'API key not valid. Please pass a valid API key.', details: [{ reason: 'API_KEY_INVALID' }] } });
    if (key === 'g-rate') return reply(429, { error: { message: 'slow down' } }, { 'retry-after': '30' });
    if (key === 'g-server') return reply(503, { error: { message: 'overloaded' } });
    const parsed = JSON.parse(raw.toString('utf8') || '{}');
    if (parsed.model === 'bad-model') return reply(400, { error: { message: 'model not found' } });
    return reply(200, { choices: [{ message: { content: 'hi from ' + key } }], content: [{ type: 'text', text: 'hi from ' + key }] });
  });
});

fake.listen(0, async () => {
  const base = `http://127.0.0.1:${fake.address().port}`;
  const TOKEN = 'x'.repeat(32);
  const env = {
    ...process.env, PORT: '18099', APP_TOKEN: TOKEN,
    GEMINI_API_KEYS: 'g-daily, g-invalid\ng-rate;g-ok1',
    GEMINI_API_KEY_2: 'g-ok2',
    GROQ_API_KEYS: 'q-1,q-2',
    OPENROUTER_API_KEYS: 'g-rate', // single key that is rate limited
    ANTHROPIC_API_KEY: 'sk-real',
    ELEVENLABS_API_KEY: 'eleven-1, eleven-bad',
    ALLOWED_MODELS: 'claude-sonnet-5-5', MAX_TOKENS_CAP: '100', RATE_PER_MINUTE: '1000', DEFAULT_DAILY_LIMIT: '3', RATE_PER_USER: '5',
    ANTHROPIC_BASE_URL: base, GEMINI_BASE_URL: base, GROQ_BASE_URL: base, OPENROUTER_BASE_URL: base,
    ELEVENLABS_BASE_URL: base + '/el',
  };
  const proxy = spawn('node', ['server.js'], { env, stdio: 'inherit' });
  await new Promise((r) => setTimeout(r, 700));
  const url = 'http://127.0.0.1:18099';
  const post = (path, body, token = TOKEN) => fetch(url + path, {
    method: 'POST',
    headers: { 'content-type': 'application/json', ...(token ? { authorization: 'Bearer ' + token } : {}) },
    body: JSON.stringify(body),
  });
  const keysSeen = (from) => seen.slice(from).map((s) => s.key);
  try {
    // health and auth
    assert.equal((await fetch(url + '/health')).status, 200);
    assert.equal((await post('/openai/gemini/chat/completions', {}, null)).status, 401);
    assert.equal((await post('/openai/gemini/chat/completions', {}, 'y'.repeat(32))).status, 401);

    // Gemini: g-daily (daily quota) and g-invalid (bad key) are skipped, g-rate (rate limit) is skipped, g-ok1 answers.
    // The conversation must arrive unchanged at the key that answers.
    const convo = { model: 'm', messages: [{ role: 'user', content: 'pehli baat' }, { role: 'assistant', content: 'jawab' }, { role: 'user', content: 'doosri baat' }], max_tokens: 5000 };
    let start = seen.length;
    let r = await post('/openai/gemini/chat/completions', convo);
    assert.equal(r.status, 200);
    assert.equal((await r.json()).choices[0].message.content, 'hi from g-ok1');
    assert.deepEqual(keysSeen(start), ['g-daily', 'g-invalid', 'g-rate', 'g-ok1']);
    const last = JSON.parse(seen[seen.length - 1].body);
    assert.deepEqual(last.messages, convo.messages, 'conversation must be identical after a key switch');
    assert.equal(last.max_tokens, 100, 'max_tokens cap');

    // Next request goes straight to the key that worked (resting keys are not retried).
    start = seen.length;
    r = await post('/openai/gemini/chat/completions', convo);
    assert.equal(r.status, 200);
    assert.deepEqual(keysSeen(start), ['g-ok1']);

    // A bad request is returned as it is and does NOT burn through the keys.
    start = seen.length;
    r = await post('/openai/gemini/chat/completions', { model: 'bad-model', messages: [] });
    assert.equal(r.status, 400);
    assert.equal(seen.length - start, 1);

    // Groq works with its own pool.
    r = await post('/openai/groq/chat/completions', convo);
    assert.equal(r.status, 200);

    // A pool whose only key is limited answers 429 with Retry-After, so the phone moves to another provider.
    r = await post('/openai/openrouter/chat/completions', convo);
    assert.equal(r.status, 429);
    assert.ok(r.headers.get('retry-after'));
    start = seen.length;
    r = await post('/openai/openrouter/chat/completions', convo);
    assert.equal(r.status, 429);
    assert.equal(seen.length - start, 0, 'a resting key is not called again');

    // Claude: model list and key injection
    r = await post('/v1/messages', { model: 'other', max_tokens: 1, messages: [] });
    assert.equal(r.status, 400);
    r = await post('/v1/messages', { model: 'claude-sonnet-5-5', max_tokens: 1, messages: [] });
    assert.equal(r.status, 200);
    assert.equal(seen[seen.length - 1].key, 'sk-real');

    // ElevenLabs: only the first key is used; audio is passed on; upload and delete work.
    start = seen.length;
    r = await post('/elevenlabs/v1/text-to-speech/abc123/stream?output_format=pcm_24000', { text: 'hello' });
    assert.equal(r.status, 200);
    assert.deepEqual([...new Uint8Array(await r.arrayBuffer())], [1, 2, 3, 4, 5, 6]);
    assert.equal(seen[start].key, 'eleven-1');
    assert.ok(seen[start].path.includes('output_format=pcm_24000'));
    r = await fetch(url + '/elevenlabs/v1/voices/add', { method: 'POST', headers: { authorization: 'Bearer ' + TOKEN, 'content-type': 'multipart/form-data; boundary=x' }, body: Buffer.alloc(300000, 7) });
    assert.equal(r.status, 200);
    assert.equal((await r.json()).got, 300000);
    r = await fetch(url + '/elevenlabs/v1/voices/v123', { method: 'DELETE', headers: { authorization: 'Bearer ' + TOKEN } });
    assert.equal(r.status, 200);
    assert.equal(seen[seen.length - 1].method, 'DELETE');
    r = await post('/elevenlabs/v1/user', {});
    assert.equal(r.status, 404, 'other ElevenLabs paths are blocked');

    // /status shows counts and masked keys only.
    r = await fetch(url + '/status', { headers: { authorization: 'Bearer ' + TOKEN } });
    const status = await r.json();
    assert.equal(status.gemini.keys, 5);
    assert.equal(status.groq.keys, 2);
    assert.equal(status.elevenlabs.keys, 1);
    assert.ok(!JSON.stringify(status).includes('g-ok1'.padEnd(10, 'z')), 'no full key');
    assert.ok(status.gemini.resting.length >= 3);
    assert.ok(status.gemini.resting.every((k) => /^#\d+ …/.test(k.key)));

    // ---------------------------------------------------------------- personal users
    const admin = (path, method, body) => fetch(url + path, {
      method, headers: { authorization: 'Bearer ' + TOKEN, 'content-type': 'application/json' }, body: body ? JSON.stringify(body) : undefined,
    });
    const asUser = (tok, path, body, method = 'POST') => fetch(url + path, {
      method, headers: { authorization: 'Bearer ' + tok, 'content-type': 'application/json' }, body: method === 'GET' ? undefined : JSON.stringify(body || {}),
    });
    const g = '/openai/gemini/chat/completions';

    // The owner makes a token with a limit of 3 requests a day.
    r = await admin('/admin/users', 'POST', { name: 'Rahul', daily_limit: 3 });
    assert.equal(r.status, 200);
    const rahul = await r.json();
    assert.ok(rahul.token.startsWith('ma1.'));
    for (let i = 0; i < 3; i++) assert.equal((await asUser(rahul.token, g, convo)).status, 200);
    r = await asUser(rahul.token, g, convo);
    assert.equal(r.status, 429);
    assert.ok((await r.json()).error.message.includes('limit'), 'daily limit message');
    assert.ok(Number(r.headers.get('retry-after')) > 0);

    // /me shows what is left; the owner has no limit.
    r = await asUser(rahul.token, '/me', null, 'GET');
    let me = await r.json();
    assert.equal(me.name, 'Rahul');
    assert.equal(me.remaining_today, 0);
    assert.equal(me.claude, false);
    assert.equal(me.voice, false);
    me = await (await asUser(TOKEN, '/me', null, 'GET')).json();
    assert.equal(me.admin, true);

    // Paid Claude and voice are off unless switched on; users cannot reach the owner pages.
    r = await asUser(rahul.token, '/v1/messages', { model: 'claude-sonnet-5-5', max_tokens: 1, messages: [] });
    assert.equal(r.status, 403);
    r = await asUser(rahul.token, '/elevenlabs/v1/text-to-speech/abc/stream', { text: 'x' });
    assert.equal(r.status, 403);
    assert.equal((await asUser(rahul.token, '/status', null, 'GET')).status, 403);
    assert.equal((await asUser(rahul.token, '/admin/usage', null, 'GET')).status, 403);
    assert.equal((await asUser(rahul.token, '/admin/users', { name: 'x' })).status, 403);

    // A second user with Claude on and a larger limit; the per-minute rate limit (5) still applies.
    const priya = await (await admin('/admin/users', 'POST', { name: 'Priya', daily_limit: 50, claude: true })).json();
    r = await asUser(priya.token, '/v1/messages', { model: 'claude-sonnet-5-5', max_tokens: 1, messages: [] });
    assert.equal(r.status, 200);
    for (let i = 0; i < 4; i++) assert.equal((await asUser(priya.token, g, convo)).status, 200);
    r = await asUser(priya.token, g, convo);
    assert.equal(r.status, 429);
    assert.ok((await r.json()).error.message.includes('Too many requests'), 'rate limit message');

    // A changed or invented token is refused.
    const [pre, body, sig] = rahul.token.split('.');
    const forged = JSON.parse(Buffer.from(body, 'base64url').toString());
    forged.l = 100000;
    const forgedToken = [pre, Buffer.from(JSON.stringify(forged)).toString('base64url'), sig].join('.');
    assert.equal((await asUser(forgedToken, '/me', null, 'GET')).status, 401);
    assert.equal((await asUser('ma1.abc.def', '/me', null, 'GET')).status, 401);

    // The make-token.js tool makes tokens the server accepts (no server call needed).
    const out = require('child_process').execFileSync('node', ['make-token.js', 'Amit', '40', '--claude'], { env: { ...process.env, APP_TOKEN: TOKEN } }).toString();
    const cliToken = out.trim().split('\n').pop();
    me = await (await asUser(cliToken, '/me', null, 'GET')).json();
    assert.equal(me.name, 'Amit');
    assert.equal(me.daily_limit, 40);
    assert.equal(me.claude, true);

    // Usage list and revoke.
    const usageList = await (await admin('/admin/usage', 'GET')).json();
    assert.ok(usageList.users.some((u) => u.name === 'Rahul' && u.used_today === 3));
    r = await admin('/admin/revoke', 'POST', { id: priya.id });
    assert.equal(r.status, 200);
    assert.equal((await asUser(priya.token, g, convo)).status, 403);
    assert.equal((await asUser(cliToken, '/me', null, 'GET')).status, 200, 'other users are not affected');

    console.log('ALL SERVER TESTS PASSED');
  } catch (e) {
    console.error('TEST FAILED:', e);
    process.exitCode = 1;
  } finally {
    proxy.kill();
    fake.close();
  }
});
