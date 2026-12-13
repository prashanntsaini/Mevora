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
    ALLOWED_MODELS: 'claude-sonnet-5-5', MAX_TOKENS_CAP: '100', RATE_PER_MINUTE: '1000',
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

    console.log('ALL SERVER TESTS PASSED');
  } catch (e) {
    console.error('TEST FAILED:', e);
    process.exitCode = 1;
  } finally {
    proxy.kill();
    fake.close();
  }
});
