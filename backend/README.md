# pullwise-backend (Java / Spring Boot)

The reviewer service of PullWise, rewritten in Java 21 and Spring Boot 3 from the
[Go version](https://github.com/chxragsaxena/PullWise-Code-Reviewer-And-Mentor). Paste a GitHub pull
request: it runs deterministic checks and an AI review, explains each finding with a lesson, and
answers questions about the repository.

It is a drop-in replacement: the same REST API, JSON shapes, cookies, server-sent events,
environment variables and database tables. The React frontend works unchanged, and an existing
database from the Go service keeps working.

## How a review works

1. **Fetch.** Get the PR's metadata, changed files and their contents from GitHub.
2. **Analyze.** Tree-sitter parses Go, TypeScript and Python files, and the analyzers run the skill
   checks (ignored errors, `any` types, bare `except`, high complexity, and others).
3. **AI pass.** Groq (`openai/gpt-oss-120b`), or Claude when `ANTHROPIC_API_KEY` is set, reviews the
   diff against the skills and any custom rules, using related code from the knowledge service when
   it is configured.
4. **Scope.** Only findings on lines the PR touched are kept.
5. **Store and stream.** Findings are saved to PostgreSQL, and progress is streamed to the browser
   over server-sent events.

## Code map

| Package | What it does |
|---|---|
| `api` | REST controllers, JSON errors, rate limits, request logging |
| `service` | Runs reviews on a worker pool, with timeouts, the event broker and diff scoping |
| `analyzer` | Tree-sitter checks for Go, TypeScript and Python |
| `ai` | Prompts, the Groq client and the Claude client (official Anthropic Java SDK); both return strict JSON |
| `ask` | "Ask about this repo": search, citations and answers |
| `skills` | Loads the bundled review skills, checks and lessons |
| `rules` | Users' custom rules, turned into an extra AI skill |
| `github` | GitHub REST client |
| `knowledge` | Client for the knowledge service (signed tokens, optional mutual TLS) |
| `auth` | GitHub OAuth login, sessions, encrypted tokens |
| `store` | PostgreSQL access and migrations |
| `config` | Settings from the environment and bean wiring |

## Run it

From the repo root:

```
cp .env.example .env       # POSTGRES_PASSWORD, plus GROQ_API_KEY / GITHUB_TOKEN for full reviews
docker compose up -d --build
curl http://127.0.0.1:8080/readyz
```

Without Docker (needs JDK 21): `./mvnw -pl backend package`, then
`java -jar backend/target/pullwise-backend.jar` with `DATABASE_URL` set.

## Settings

| Variable | Default | Meaning |
|---|---|---|
| `DATABASE_URL` | required | `postgres://user:pass@host:5432/db?sslmode=disable` |
| `ADDR` | `:8080` | Listen address |
| `GITHUB_TOKEN` | | Raises GitHub's rate limit from 60 to 5000 requests an hour |
| `GROQ_API_KEY` | | Turns on the AI review and "ask"; without it reviews are deterministic only |
| `ANTHROPIC_API_KEY` | | Reviews use Claude instead of Groq ("ask" still uses Groq) |
| `CLAUDE_MODEL` | `claude-opus-5-5` | The Claude model for reviews |
| `GITHUB_OAUTH_CLIENT_ID`, `GITHUB_OAUTH_CLIENT_SECRET`, `GITHUB_OAUTH_REDIRECT_URL`, `SESSION_SECRET` | | GitHub login |
| `FRONTEND_URL` | `http://localhost:5173` | Where login redirects back to |
| `SECURE_COOKIES` | `false` | Set `true` behind HTTPS |
| `KNOWLEDGE_URL`, `KNOWLEDGE_JWT_SECRET` | | The knowledge service, for related code |
| `KNOWLEDGE_JWT_ISSUER`, `KNOWLEDGE_JWT_AUDIENCE` | `pullwise`, `pullwise-knowledge` | Token claims |
| `KNOWLEDGE_TLS_CA_FILE`, `KNOWLEDGE_TLS_CERT_FILE`, `KNOWLEDGE_TLS_KEY_FILE` | | Mutual TLS to the knowledge service |
| `MAX_CONCURRENT_REVIEWS`, `MAX_QUEUED_REVIEWS` | `2`, `50` | Worker pool size and queue limit |
| `REVIEW_TIMEOUT` | `5m` | Time limit for one review |
| `CREATE_RATE_PER_MINUTE`, `CREATE_BURST` | `20`, `10` | Rate limit for new reviews, per client (0 turns it off) |
| `ASK_RATE_PER_MINUTE`, `ASK_BURST` | `10`, `5` | Rate limit for questions |

## Differences from the Go version

- The Go analyzer uses tree-sitter here instead of `go/ast`; the checks and messages are the same.
- Skills are bundled inside the jar (there is no `SKILLS_DIR`).
- The Claude provider is switched on by `ANTHROPIC_API_KEY` (the Go server never wired it up). It uses
  `claude-opus-5-5` with structured JSON output in place of a forced tool call, which current Claude models
  reject. If a safety classifier declines a review, the API retries it on a fallback model.
- The `askeval` and `skilleval` evaluation tools are not ported.

## Tests

```
./mvnw -pl backend test
```

Store tests run only when `TEST_DATABASE_URL` points at a database whose name ends in `_test`.
