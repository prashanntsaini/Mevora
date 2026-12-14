// Makes a personal token for one user, without calling the server (works even while Render sleeps).
//   APP_TOKEN=your-admin-token node make-token.js "Rahul" 100 --days 30 --claude --voice
// Arguments: name, requests per day (default 100). Flags: --days N (expiry), --claude (may use paid Claude), --voice (may use ElevenLabs).
const { secretFor, makeUserToken } = require('./tokens');

const args = process.argv.slice(2);
const flag = (name) => args.includes(name);
const value = (name) => { const i = args.indexOf(name); return i >= 0 ? args[i + 1] : undefined; };
const positional = args.filter((a, i) => !a.startsWith('--') && args[i - 1] !== '--days');
const appToken = process.env.APP_TOKEN;
if (!appToken) {
  console.error('Set APP_TOKEN first, e.g.  APP_TOKEN=xxxx node make-token.js "Rahul" 100');
  process.exit(1);
}
const { token, payload } = makeUserToken(secretFor(appToken), {
  name: positional[0] || 'user',
  limit: Number(positional[1] || 100),
  days: Number(value('--days') || 0),
  claude: flag('--claude'),
  voice: flag('--voice'),
});
console.log(`User: ${payload.n}  id: ${payload.i}  limit/day: ${payload.l || 'default'}  claude: ${!!payload.c}  voice: ${!!payload.v}` +
  (payload.e ? `  expires: ${new Date(payload.e * 1000).toISOString().slice(0, 10)}` : ''));
console.log(token);
