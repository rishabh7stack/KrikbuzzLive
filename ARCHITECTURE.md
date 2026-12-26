# Krikbuzz Live — Architecture

## System context

```mermaid
flowchart LR
    Fan[Fan browser / mobile] -->|HTTPS| FE[React + Vite frontend]
    FE -->|REST + JWT| API[Spring Boot API]
    FE <-->|WSS /ws| WS[WebSocket handler]
    API --> SVC[Domain services]
    WS --> SVC
    SVC --> DB[(PostgreSQL / Neon)]
    SVC --> AI[Gemini API]
    SIM[Scheduled cricket simulator] --> SVC
    SVC -->|persisted ball + event| DB
    SVC -->|live event broadcast| WS
```

## Runtime components

### Frontend

- React 19 application built with Vite.
- Uses `VITE_API_BASE_URL` for REST calls and `VITE_WS_BASE_URL` for WebSocket.
- Stores the returned JWT in browser session state and sends it as a bearer token on protected API requests.
- Main user surfaces: live matches, match commentary/scorecard, Match AI, predictions, leaderboard and fan community chat.

### Backend

- Java 25 and Spring Boot 4.
- Spring MVC controllers expose REST endpoints.
- Spring Security protects authenticated APIs; JWT filter resolves the bearer token and loads the user.
- Spring Data JPA repositories persist users, matches, balls, predictions and chat messages.
- `CricketWebSocketHandler` manages per-match sessions, sends persisted missed balls after a `since` sequence cursor and broadcasts new events.
- `CricketSimulator` creates demo ball events on a scheduled three-second interval.
- `GeminiService` calls Gemini from the backend. `MatchController` builds a match-context prompt, caches answers and applies request limits.

### Persistence

Neon PostgreSQL is the durable store. JPA entities define the schema and Hibernate updates it using the configured `ddl-auto=update` setting.

## Data model

```mermaid
erDiagram
    APP_USER {
        bigint id PK
        string email UK
        string password_hash
        string name
        string role
        datetime created_at
    }
    MATCH {
        string id PK
        string team_a
        string team_b
        string status
        string venue
        datetime created_at
    }
    BALL {
        bigint id PK
        string match_id FK
        bigint seq
        int innings
        int match_cycle
        int over_number
        int ball_number
        int runs
        boolean wicket
        boolean legal_delivery
        string commentary
        string commentary_status
    }
    PREDICTION {
        bigint id PK
        bigint user_id FK
        string match_id FK
        int match_cycle
        int innings
        int over_number
        string bucket
        int points
        boolean scored
    }
    CHAT_MESSAGE {
        bigint id PK
        string match_id FK
        bigint user_id FK
        string text
        datetime created_at
    }
    APP_USER ||--o{ PREDICTION : submits
    MATCH ||--o{ BALL : contains
    MATCH ||--o{ PREDICTION : receives
    MATCH ||--o{ CHAT_MESSAGE : hosts
    APP_USER ||--o{ CHAT_MESSAGE : writes
```

The current entities use scalar IDs for several relationships rather than JPA object relationships. The database also enforces a unique ball sequence per match and one prediction per user/match/cycle/innings/over.

## Live event flow

1. The frontend requests the latest sequence for a match.
2. It opens `/ws?matchId=demo&since=<last-sequence>`.
3. The handler registers the session and replays persisted balls whose sequence is greater than the cursor.
4. The scheduled simulator persists a new ball and downstream services broadcast the event to active sessions.
5. The frontend updates score/commentary state and retains the latest sequence for reconnect.

This sequence-cursor design allows a reconnecting client to request missed persisted ball events rather than relying only on transient socket delivery.

## AI request flow

1. An authenticated client posts a question to `/api/matches/{id}/ask`.
2. The backend validates question length and match existence.
3. It builds a prompt from persisted innings/score data and applies unsupported-player-data safeguards.
4. A cache and in-memory daily/per-user limits reduce repeated Gemini calls.
5. Gemini is called server-side; the API key remains in backend environment variables.
6. The answer and source label are returned to the client.

## Security boundaries

- Passwords are BCrypt-hashed before storage.
- JWTs authenticate protected REST requests.
- Database and Gemini credentials are backend-only.
- CORS and WebSocket origin allowlists include the configured frontend origin.
- Admin-only simulation and commentary monitoring operations require an ADMIN authority.
- The public demo should not contain committed test passwords or production secrets.

## Trade-offs and limitations

| Decision | Benefit | Trade-off / limitation |
|---|---|---|
| Single Spring Boot service | Simple deployment and shared domain logic | API, simulator, AI and socket workloads share one process |
| PostgreSQL + JPA | Durable records and relational constraints | Hibernate `ddl-auto=update` is convenient for a demo, not a substitute for versioned migrations |
| WebSocket plus sequence replay | Low-latency events with reconnect catch-up | In-memory active sessions are local to one backend instance; multi-instance fan-out needs a broker |
| Scheduled demo simulator | Always-changing demonstration match without an external feed | Simulated data is not official match data |
| Gemini called server-side | Keeps provider key private and can ground answers in DB state | Provider quota, latency and availability affect AI features |
| In-memory AI cache/rate limits | Low setup cost for a single instance | Limits reset on restart and are not shared across instances |
| JWT in browser session storage | Simple stateless demo authentication | XSS exposure remains a concern; production may prefer secure, HttpOnly cookies and refresh-token rotation |
| Free hosting tiers | Low/no-cost public demo | Sleep, quota and restart policies can affect availability |

## Scaling path

For a higher-traffic production system: use database migrations, a shared cache/rate-limit store, a message broker for multi-instance WebSocket fan-out, external observability, durable job processing, and managed secrets. Replace the demo simulator with a licensed/verified cricket data provider where real match data is required.
