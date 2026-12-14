// Personal user tokens. A token is "ma1.<payload>.<signature>"; the signature is an HMAC with a secret only the
// server knows, so nobody can make or change a token. The server keeps no user list: it just checks the signature.
// Changing APP_TOKEN (or USER_TOKEN_SECRET) in Render makes every user token invalid at once.
const crypto = require('crypto');

function secretFor(appToken) {
  return process.env.USER_TOKEN_SECRET
    ? crypto.createHash('sha256').update('myassistant-users:' + process.env.USER_TOKEN_SECRET).digest()
    : crypto.createHash('sha256').update('myassistant-users:' + appToken).digest();
}

const b64u = (buf) => Buffer.from(buf).toString('base64url');

function sign(secret, body) {
  return crypto.createHmac('sha256', secret).update(body).digest('base64url');
}

/** opts: { name, limit (requests per day), voice, claude, days (valid for N days; 0 = no expiry) } */
function makeUserToken(secret, opts) {
  const payload = {
    i: crypto.randomBytes(6).toString('hex'),
    n: String(opts.name || 'user').slice(0, 40),
    l: Number.isFinite(opts.limit) && opts.limit > 0 ? Math.floor(opts.limit) : 0,
    v: opts.voice ? 1 : 0,
    c: opts.claude ? 1 : 0,
    t: Math.floor(Date.now() / 1000),
  };
  if (opts.days > 0) payload.e = payload.t + Math.floor(opts.days * 86400);
  const body = b64u(JSON.stringify(payload));
  return { token: `ma1.${body}.${sign(secret, body)}`, payload };
}

/** Returns the payload when the token is genuine and not expired, otherwise null. */
function verifyUserToken(secret, token) {
  const m = /^ma1\.([A-Za-z0-9_-]+)\.([A-Za-z0-9_-]+)$/.exec(token || '');
  if (!m) return null;
  const expected = sign(secret, m[1]);
  const a = Buffer.from(m[2]);
  const b = Buffer.from(expected);
  if (a.length !== b.length || !crypto.timingSafeEqual(a, b)) return null;
  let payload;
  try {
    payload = JSON.parse(Buffer.from(m[1], 'base64url').toString('utf8'));
  } catch (e) {
    return null;
  }
  if (!payload || typeof payload.i !== 'string') return null;
  if (payload.e && Date.now() / 1000 > payload.e) return null;
  return payload;
}

module.exports = { secretFor, makeUserToken, verifyUserToken };
