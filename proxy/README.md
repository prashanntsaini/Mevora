# My Assistant — Claude proxy (optional)

Keeps your Anthropic API key on a server you own instead of inside the APK. About 150 lines, no dependencies, Node 18+.

## Deploy on Render
1. Put this `proxy` folder in a GitHub repo (it can be its own repo or a folder; if a folder, set Render's "Root Directory" to `proxy`).
2. Render dashboard > New > Blueprint (uses `render.yaml`) or New > Web Service: Build `npm install`, Start `npm start`.
3. Environment: `ANTHROPIC_API_KEY` = your key. `APP_TOKEN` = a long random string (Render can generate it; copy it from the Environment tab).
   Optional: `ALLOWED_MODELS` (default in render.yaml: `claude-sonnet-5-5`; change it if you use another model in the app), `MAX_TOKENS_CAP`, `RATE_PER_MINUTE`.
4. After deploy, open `https://YOUR-NAME.onrender.com/health`: it must show `{"ok":true}`.
5. In the app: Settings > Claude proxy: switch on, URL `https://YOUR-NAME.onrender.com`, token = APP_TOKEN, Save, then press "Test" on the Claude card.

## Local check
`node test.js` starts a fake Anthropic and the proxy, and checks token, model list, token cap, rate limit and error pass-through.

## Notes
- Requests are not stored or logged by this server (only start-up and crash messages go to Render's log).
- Anyone who gets APP_TOKEN can spend your Anthropic credit through this server: keep it secret, rotate it in Render if it leaks,
  and set a monthly spend limit in the Anthropic console.
- The free Render plan sleeps when idle; the first request after a pause can take up to about a minute.
- No streaming (the app does not use it).
