// Local self-test: starts a fake Anthropic, starts the proxy against it, checks the behaviour.
const { spawn } = require('child_process');
const http = require('http');
const assert = require('assert');

const fake = http.createServer((req, res) => {
  let b = '';
  req.on('data', (c) => (b += c));
  req.on('end', () => {
    const seen = { key: req.headers['x-api-key'], version: req.headers['anthropic-version'], body: JSON.parse(b) };
    if (seen.body.model === 'boom') {
      res.writeHead(429, { 'content-type': 'application/json' });
      return res.end(JSON.stringify({ error: { message: 'rate limited upstream' } }));
    }
    res.writeHead(200, { 'content-type': 'application/json' });
    res.end(JSON.stringify({ content: [{ type: 'text', text: 'hi' }], seen }));
  });
});

fake.listen(0, async () => {
  const fakePort = fake.address().port;
  const TOKEN = 'x'.repeat(32);
  const env = {
    ...process.env, PORT: '18099', ANTHROPIC_API_KEY: 'sk-real', APP_TOKEN: TOKEN,
    ALLOWED_MODELS: 'claude-sonnet-5-5,boom', MAX_TOKENS_CAP: '100', RATE_PER_MINUTE: '4',
    ANTHROPIC_BASE_URL: `http://127.0.0.1:${fakePort}`,
  };
  const proxy = spawn('node', ['server.js'], { env, stdio: 'inherit' });
  await new Promise((r) => setTimeout(r, 600));
  const call = (opts, body) => fetch('http://127.0.0.1:18099' + (opts.path || '/v1/messages'), {
    method: opts.method || 'POST',
    headers: { 'content-type': 'application/json', ...(opts.auth === false ? {} : { authorization: 'Bearer ' + (opts.token || TOKEN) }) },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  try {
    let r = await call({ path: '/health', method: 'GET', auth: false });
    assert.equal(r.status, 200);
    r = await call({ auth: false }, { model: 'claude-sonnet-5-5' });
    assert.equal(r.status, 401);
    r = await call({ token: 'y'.repeat(32) }, { model: 'claude-sonnet-5-5' });
    assert.equal(r.status, 401);
    r = await call({}, { model: 'other' });
    assert.equal(r.status, 400);
    r = await call({}, { model: 'claude-sonnet-5-5', max_tokens: 4096, messages: [] });
    assert.equal(r.status, 200);
    const j = await r.json();
    assert.equal(j.seen.key, 'sk-real');           // real key added by the proxy
    assert.equal(j.seen.body.max_tokens, 100);     // capped
    r = await call({}, { model: 'boom' });
    assert.equal(r.status, 429);                   // upstream error passed through
    assert.match((await r.json()).error.message, /upstream/);
    r = await call({}, { model: 'claude-sonnet-5-5', stream: true });
    assert.equal(r.status, 400);
    r = await call({}, { model: 'claude-sonnet-5-5' });
    assert.equal(r.status, 429);                   // 5th authenticated request in the minute
    console.log('ALL PROXY TESTS PASSED');
  } catch (e) {
    console.error('TEST FAILED', e);
    process.exitCode = 1;
  } finally {
    proxy.kill();
    fake.close();
  }
});
