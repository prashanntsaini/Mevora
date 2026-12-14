# My Assistant server (Render): all API keys live here, none on the phone

No dependencies, Node 18+. The app talks only to this server with one token (APP_TOKEN). The server adds the real key.

## Deploy on Render
1. Repo has `render.yaml` and the `proxy` folder at the top level.
2. Render > New > Web Service > your repo. Settings:
   - Root Directory: `proxy`
   - **Build Command: `npm install`** (the full words; `npm` alone fails and prints npm's help)
   - **Start Command: `npm start`**
3. Environment (add what you have; nothing else is needed):

| Variable | What to put |
|---|---|
| `APP_TOKEN` | long random string (24+ characters). Same value goes into the app |
| `GEMINI_API_KEYS` | all your Google keys, separated by commas or new lines (25, 50, as many as you have) |
| `GROQ_API_KEYS` | Groq keys, same way |
| `OPENROUTER_API_KEYS` | OpenRouter keys, same way |
| `ANTHROPIC_API_KEY` (or `ANTHROPIC_API_KEYS`) | Claude key(s) |
| `ELEVENLABS_API_KEY` | one ElevenLabs key (see note below) |
| `ALLOWED_MODELS` | optional, Claude model names allowed |
| `DEFAULT_DAILY_LIMIT`, `RATE_PER_USER` | optional, limits for personal tokens (see below) |

   Instead of one long list you can also add `GEMINI_API_KEY_1`, `GEMINI_API_KEY_2`, ... one per variable.
4. Open `https://YOUR-NAME.onrender.com/health`: it must show `{"ok":true}`.
5. App > Settings > Server (keys): switch Server mode on, URL `https://YOUR-NAME.onrender.com`, token = APP_TOKEN, Save. Then API keys > Test on each provider.

## How key switching works
- The server stays on one key until it hits a limit, then moves to the next key and sends the **same request again**.
  The phone sends the whole conversation (and tool results) with every request, so nothing is lost when the key changes.
- Limit reached (429), daily quota finished, or no credit: that key rests (about 1 minute for a rate limit, 6 hours for a daily quota, 1 hour for no credit) and the next key is used.
- Rejected key (invalid or blocked): rests 12 hours and is skipped. Fix it in Environment and redeploy.
- A wrong request (bad model name, bad JSON) is returned as it is. It is NOT retried on every key.
- Server trouble (5xx, timeout): tried once more on another key, then the phone moves to its next provider (Groq, OpenRouter, Claude).
- All keys of a provider resting: the server answers 429 and the phone uses the next provider in its order. Chat memory (last 6 exchanges) is shared by all providers.
- `KEY_STRATEGY=round-robin` spreads requests over all keys instead of finishing one key first.
- Google free quota is counted per project. 25 keys from 25 different projects give 25 times the limit; keys made in the same project share one limit.

## Many people: personal tokens, limits, safety
`APP_TOKEN` is the **owner** token (yours): no daily limit, Claude and voice allowed, owner pages allowed. Never give it to anyone.
Everyone else gets a **personal token**. The server can check it without keeping any user list, and nobody can make or change one.

**Make a token** (pick one way; replace the words in capitals):
```
curl -s -X POST https://myassistant-po31.onrender.com/admin/users \
  -H "Authorization: Bearer APNA_APP_TOKEN" -H "content-type: application/json" \
  -d '{"name":"Rahul","daily_limit":100,"days":30}'
```
or, with Node: `APP_TOKEN=APNA_APP_TOKEN node make-token.js "Rahul" 100 --days 30`.
Add `"claude":true` (or `--claude`) to let that person use your paid Claude key, `"voice":true` (or `--voice`) for ElevenLabs.
Both are off by default so nobody can spend the paid keys by accident. Send the `ma1....` token to the person; they paste it in
App > Settings > Server (keys) > personal token. The server address is already filled in.

| What | How |
|---|---|
| Who used how much today | `GET /admin/usage` (owner token) |
| Block one person at once | `POST /admin/revoke` with `{"id":"..."}` (the id is shown when the token is made). Add the id to `REVOKED_USERS` in Render to keep it blocked after a restart |
| Block everyone / rotate | change `APP_TOKEN` in Render: every personal token stops working |
| A person's own view | `GET /me` shows their daily limit and what is left |

Safety built in: separate daily limit and per-minute limit for every person (`DEFAULT_DAILY_LIMIT`, `RATE_PER_USER`), guesses at wrong tokens
are slowed down, paid Claude and voice need to be switched on per person, owner pages are owner-only, request size caps, no request text is stored or logged.

Limits to know:
- Counters live in the server's memory. They reset when Render restarts or the free plan sleeps and wakes. For hard monthly control also set spend limits in the Anthropic, Google and ElevenLabs dashboards.
- One spoken command uses about 1 to 4 AI requests, so a limit of 100 is roughly 30 to 50 commands a day.
- A person with a token can share it. Use `days` so tokens expire, and revoke when needed.
- Google Sign-In and Play Integrity (proof that the request comes from the real Play Store app) are not built in: they need your Google Cloud and Play Console set up first. They can be added on top of this design.
- Free Google keys will not stretch to many users. Watch `/admin/usage` and `/status`, and lower the daily limits if keys run out.

## Check the keys
`GET /status` with header `Authorization: Bearer APP_TOKEN` shows, per provider, how many keys are ready and which rest and why. Keys are shown only as `#3 …ab12`.

## ElevenLabs note
A cloned voice belongs to one ElevenLabs account, so the server uses only the first ElevenLabs key. If it runs out, replies fall back to the phone's voice.

## Local check
`node test.js` starts a fake upstream and the server and checks key switching, bad keys, no retry of bad requests, token cap, audio streaming and the status page.

## Notes
- Request texts are not stored or logged (only start-up lines and "key #3 resting: reason" go to Render's log, never a full key).
- Anyone with APP_TOKEN can spend your keys through this server. Keep it secret and rotate it in Render if it leaks.
- Free Render sleeps when idle; the first request after a pause can take about a minute.
- No streaming for chat (the app does not use it); only voice audio is streamed.
- Picovoice wake word key cannot live on the server (it runs inside the phone). The default Offline wake word needs no key.

## Build failed on Render? Check in this order
1. Log says `Running build command 'npm'` and prints npm help: Build Command is only `npm`. Set it to `npm install`.
2. "package.json not found": Root Directory is not `proxy` (a root `package.json` also works).
3. "No API keys found" or "APP_TOKEN must be set": add them in Environment, then Manual Deploy.
4. "APP_TOKEN is too short": use at least 24 characters.
