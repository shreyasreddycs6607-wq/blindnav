# BlindNav backend

Advisory cloud features only: scene description, questions, Kannada/Telugu OCR, place search, walking routes, SOS text messages.
**No obstacle warning runs here.** Those stay on the phone.

## Run
```
pip install -r requirements.txt
python -m pytest -q                       # 26 tests, no network or keys needed
set GEMINI_API_KEY=...                     # from Google AI Studio; keep keys in this server's environment, never in the app or in chat
set GOOGLE_MAPS_API_KEY=...                # optional; also ANTHROPIC_API_KEY / OPENAI_API_KEY as fallbacks
set BLINDNAV_SECRET=some-long-random-string
python -m uvicorn app.main:app --host 0.0.0.0 --port 8000
```
Point the app's Settings > Server address at `http://<this-pc-ip>:8000` (phone and PC on the same Wi-Fi; allow the port in Windows Firewall).

## Settings (environment variables)
| Variable | Purpose |
|---|---|
| `GEMINI_API_KEY`, `GEMINI_MODEL` | Google Gemini (default model `gemini-3.5-flash-lite`, which Google names as the replacement for the retired 2.5 Flash; checked 23 Dec 2026) |
| `ANTHROPIC_API_KEY`, `ANTHROPIC_MODEL` | Anthropic (default model `claude-haiku-5-5`) |
| `OPENAI_API_KEY`, `OPENAI_BASE_URL`, `OPENAI_MODEL` | Any OpenAI-compatible API |
| `BLINDNAV_PROVIDERS` | Order tried, default `gemini,anthropic,openai`. Unconfigured ones are skipped; if one fails the next is used |
| `GOOGLE_MAPS_API_KEY` | Enables Google Places (search) and Routes (walking). Enable "Places API (New)" and "Routes API" for the key in Google Cloud. If unset or if Google fails, OpenStreetMap (Photon, then Nominatim, + Valhalla) is used |
| `BLINDNAV_SECRET` | Signs login tokens. Set it, or tokens die on every restart |
| `BLINDNAV_REGISTER_KEY` | If set, the app must send this key to register (type it in Settings > Server key) |
| `BLINDNAV_RATE_PER_MIN` (60), `BLINDNAV_SOS_PER_HOUR` (3) | Per-device limits |
| `BLINDNAV_AI_PER_DEVICE_DAY` (100), `BLINDNAV_AI_PER_DAY` (1000), `BLINDNAV_SOS_PER_DAY` (50) | Daily caps per device and for everyone together. Counted in memory: a restart (or the free server going to sleep) resets them, so **also set a quota or budget at the AI provider** |
| `PHOTON_URL`, `VALHALLA_URL` | Place search and routing (defaults are free public demo servers: fine for testing, not for real use) |
| `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, `TWILIO_FROM` | Enables SOS text messages |

## Endpoints
`GET /v1/health`, `POST /v1/auth/register`, `POST /v1/vision/scene`, `POST /v1/vision/ask`, `POST /v1/ocr/read`,
`POST /v1/assistant/chat`, `GET /v1/nav/search`, `GET /v1/nav/where`, `GET /v1/weather` (Open-Meteo, free for non-commercial use), `POST /v1/nav/route`, `POST /v1/emergency/notify`,
and live location sharing: `POST /v1/track/start`, `POST /v1/track/{id}/update`, `POST /v1/track/{id}/stop`,
`GET /v1/track/{id}` (public JSON) and `GET /t/{id}` (the page a contact opens, refreshes every 10 s).

## Live location sharing (SOS)
- `BLINDNAV_PUBLIC_URL`: the address contacts can reach, e.g. `https://blindnav.example.com`. **Required in practice:** if unset, Render's own public address is used when running there; otherwise the link uses the address the phone used, which on your home Wi-Fi (`http://192.168...`) nobody else can open. Host the server somewhere public with HTTPS (or use a tunnel) before relying on this.
- `BLINDNAV_TRACK_MAX_HOURS` (default 15): the server caps any requested duration at this.
- Shares live in memory only: restarting the server ends them. Max 3 live shares per device.
- Anyone with the link can see the position until it expires or is stopped. The link id is random (128 bits) and the page is marked noindex, but treat the link as private.
Errors are `{"error": {"code": "...", "message": "..."}}`. Interactive docs at `/docs` while running.

## Known limits
- Never run against the real Gemini, Google Maps, Anthropic, OpenAI or Twilio here: only mocked in tests, using request shapes written from memory of their docs. The first live call may need small fixes (model names, field masks, API enablement, billing).
- Google Maps Platform is billed per request beyond a free monthly allowance per service; check current pricing and set a budget alert in Google Cloud.
- Registration is anonymous. There is no Play Integrity check, so a leaked URL lets anyone register and spend your AI credit (the daily caps bound it, but a stranger could still use up the day's allowance for everyone). Add attestation before any public release.
- Server-sent SMS in India may need sender/template registration (TRAI DLT) with your SMS provider: not checked.
- Photos are sent to the AI provider you configure. Nothing is stored by this server, but check that provider's retention terms.
- HTTP only (no TLS) as written. Put it behind HTTPS before real use.
