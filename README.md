# Krikbuzz Live

A mobile-first, real-time cricket match centre with live score updates, ball-by-ball commentary, predictions, leaderboard, fan chat and a match-aware AI assistant.

## Live demo

- Frontend (active): https://krikbuzz-live.pages.dev
- Previous frontend deployment: Netlify (not the active link)
- Backend health: https://krikbuzz-live-backend-caf1.onrender.com/api/health
- Repository: https://github.com/rishabh7stack/KrikbuzzLive

The demo match is a simulated India vs Australia T20 fixture. It is not an official live sports data feed.

## Features and current status

| Feature | Implementation | Status |
|---|---|---|
| Signup and login | Spring Security, BCrypt password hashing, JWT | Implemented; normal and fresh-user/incognito flow checked by project author |
| Match centre | Spring Boot REST API and PostgreSQL | Implemented; demo match bootstrap is present |
| Ball simulator | Scheduled server-side simulator (3-second interval) | Implemented for demo data |
| Live updates | WebSocket endpoint `/ws`, sequence-based missed-ball replay | Implemented; reconnect/resume regression testing remains advisable |
| Score summary | Innings-aware score calculation | Implemented |
| Ball-by-ball feed | Ball REST endpoints and WebSocket events | Implemented |
| Match AI | Gemini API with database-grounded prompt, cache and request limits | Requires `GEMINI_API_KEY`; verify provider/model availability |
| Predictions | Per-user, per-over prediction records and scoring | Implemented; project author previously exercised the feature |
| Leaderboard | Match leaderboard endpoint | Implemented; project author previously exercised the feature |
| Fan chat | Persisted match chat plus live WebSocket broadcast | Implemented; project author previously exercised the feature |
| Admin commentary monitoring | Queue inspection and retry endpoints | Implemented; requires ADMIN role |
| Voice Ask the Match | Browser speech recognition with automatic submit after 3 seconds of silence; spoken AI replies | Implemented; browser speech support and microphone permission required |
| PWA install support | Web app manifest, install icons, service worker and cached app shell | Implemented; production app shell loaded successfully; install prompt behavior may vary by browser |
| Offline scorecard | Last saved match score, innings, overs and run rate stored locally and shown offline | Implemented and manually verified by project author with internet disabled |
| Wicket push alerts | Opt-in browser notification permission and service-worker notifications on wicket events | Experimental; notification delivery was unreliable during manual testing. Do not rely on this feature |

## Architecture at a glance

- **Frontend:** React 19 + Vite, deployed on Cloudflare Pages (`https://krikbuzz-live.pages.dev`).
- **Backend:** Java 25, Spring Boot 4, Spring MVC/WebFlux WebClient, Spring Security, JPA and WebSocket, deployed on Render (Docker-based service).
- **Database:** PostgreSQL (Neon).
- **AI:** Gemini API, called by the backend only. The API key must never be placed in frontend variables.
- **Authentication:** JWT bearer tokens; passwords are BCrypt-hashed before persistence.

See [ARCHITECTURE.md](ARCHITECTURE.md) for the component diagram, data model and trade-offs.

## Local setup

### Prerequisites

- Java 25
- Node.js 24 or compatible current LTS
- PostgreSQL 15+ (or a PostgreSQL-compatible hosted database)
- Git

### 1. Clone the repository

```bash
git clone https://github.com/rishabh7stack/KrikbuzzLive.git
cd KrikbuzzLive
```

### 2. Configure the backend

Create `backend/krikbuzz-backend/src/main/resources/application.properties` using the environment variable placeholders documented in `.env.example`, or export the variables in your shell. Do not commit real credentials.

At minimum configure:

- `SPRING_DATASOURCE_URL`
- `SPRING_DATASOURCE_USERNAME`
- `DB_PASSWORD`
- `APP_JWT_SECRET`

Generate a JWT secret with:

```bash
openssl rand -base64 32
```

The database must exist before starting the backend. The application uses Hibernate `ddl-auto=update` for this demo.

Run:

```bash
cd backend/krikbuzz-backend
./mvnw spring-boot:run
```

The API defaults to `http://localhost:8080`. Health check: `GET /api/health`.

### 3. Configure and run the frontend

In a second terminal:

```bash
cd frontend
npm ci
```

Create `frontend/.env.local`:

```dotenv
VITE_API_BASE_URL=http://localhost:8080
VITE_WS_BASE_URL=ws://localhost:8080
```

Then run:

```bash
npm run dev
```

Open the Vite URL (normally `http://localhost:5173`).

## Environment variables

See the root [`.env.example`](.env.example) for variable names and safe placeholders. Frontend variables prefixed with `VITE_` are public and bundled into browser assets; only put public service URLs there. Keep database passwords, JWT secrets and Gemini API keys on the backend host.

## API reference

The paths below are the controller mappings currently present in the repository. Protected routes require:

```http
Authorization: Bearer <JWT>
```

### Health and authentication

| Method | Path | Purpose | Access |
|---|---|---|---|
| GET | `/api/health` | Health check | Public |
| POST | `/api/auth/signup` | Create account and return JWT | Public |
| POST | `/api/auth/register` | Signup alias retained by backend | Public |
| POST | `/api/auth/login` | Authenticate and return JWT | Public |

Signup/login JSON fields: `name` (signup), `email`, `password`.

### Match and ball data

| Method | Path | Purpose |
|---|---|---|
| GET | `/api/matches` | List matches |
| POST | `/api/matches/demo` | Create or retrieve demo match (as implemented by service) |
| GET | `/api/matches/{id}/score?innings=1` | Innings score |
| GET | `/api/matches/{id}/balls` | Ball feed |
| GET | `/api/matches/{id}/balls/latest-seq` | Latest ball sequence |
| POST | `/api/matches/{id}/simulate` | Simulate a ball (ADMIN) |

### AI, chat, predictions and leaderboard

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/matches/{id}/ask` | Ask a match question |
| GET | `/api/matches/{matchId}/chat` | Read fan chat |
| POST | `/api/matches/{matchId}/chat` | Send a chat message |
| GET | `/api/matches/{matchId}/predictions` | Read predictions |
| POST | `/api/matches/{matchId}/predictions` | Submit a prediction |
| GET | `/api/matches/{matchId}/leaderboard` | Match leaderboard |
| GET | `/api/admin/commentary/queue` | Inspect commentary queue (ADMIN) |
| POST | `/api/admin/commentary/retry-failed` | Retry failed commentary (ADMIN) |

### WebSocket

- Endpoint: `/ws`
- Query parameters: `matchId` and optional `since` (last received sequence number).
- The server replays persisted balls with sequence numbers greater than `since` after connection, then streams new match events.

## Test logins

There are no shared, hard-coded public test credentials in this repository. For an evaluation account, use **Sign up** on the live site with an email address you control and a unique password, then log in with the same credentials. Do not use another person's account. If the judging brief requires pre-provisioned credentials, add them through a secure, private channel rather than committing passwords to this public repository.

## AI usage log

- Gemini is integrated through the backend `GeminiService`; the browser never receives the Gemini API key.
- The match assistant prompt is constrained to supplied database match/innings data and is instructed not to invent player-level statistics or unavailable events.
- The backend applies an in-memory answer cache, a daily request cap and a per-user cooldown to limit repeated provider calls.
- AI-generated commentary is queued and processed by backend services; generated text is associated with persisted ball records.
- AI was also used during development for code review, debugging, deployment configuration and documentation drafting. All generated changes should be reviewed and tested by the project author before submission.
- Provider access requires a valid backend `GEMINI_API_KEY`. If it is absent or unavailable, AI responses may be unavailable; core non-AI match functionality is designed to remain separate.

## Deployment notes

- Cloudflare Pages project: connect this repository's `main` branch.
- Cloudflare Pages root directory: `frontend`.
- Build command: `npm run build`.
- Build output directory: `dist`.
- Required frontend build variables: `VITE_API_BASE_URL=https://krikbuzz-live-backend-caf1.onrender.com` and `VITE_WS_BASE_URL=wss://krikbuzz-live-backend-caf1.onrender.com`.
- Render backend variables: database URL/username/password, JWT secret, frontend origin and optional Gemini key. Refer to `.env.example`.
- Neon PostgreSQL stores application records.
- The Light Cloud backend service is retained separately; the frontend's active API and WebSocket configuration points to Render.
- Free hosting tiers may sleep, restart, enforce usage quotas or change availability. Continuous uptime is not guaranteed by the hosting provider's free plan.

## Verification notes

A successful production health check was observed at `GET /api/health` returning `{"status":"ok"}`. The project author verified the active Cloudflare Pages frontend in a normal authenticated browser session, completed a fresh-user/incognito check, and manually verified that the saved scorecard appears after taking the browser offline. Voice Ask the Match was also exercised in the browser. These are manual checks, not an automated regression suite. Cross-browser coverage, load testing, and thorough WebSocket reconnect/resume testing remain outstanding. Browser notification delivery was unreliable during testing and is documented as experimental.

## Security

- Never commit `.env`, real database passwords, JWT secrets, Gemini keys, access tokens or private user data.
- Rotate any credential that has ever been exposed in chat, screenshots, logs or Git history.
- Public Vite environment variables are visible to every visitor.
- Use HTTPS/WSS for deployed traffic.
