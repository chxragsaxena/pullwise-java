# pullwise-knowledge (Java / Spring Boot)

The knowledge service for [PullWise](https://github.com/chxragsaxena/PullWise-Code-Reviewer-And-Mentor),
an AI pull-request reviewer, rewritten in Java 21 and Spring Boot 3 from the
[Go version](https://github.com/chxragsaxena/pullwise-knowledge). It indexes a repository's code and
answers "what in this repo is related to this?", so the reviewer can judge a change in the
context of the code around it.

It is a drop-in replacement: the same HTTP API ([docs/api.md](docs/api.md)), the same tokens, the
same environment variables and the same database tables. PullWise needs no changes, and an
existing database from the Go service keeps working.

```
PullWise ── signed token (+ optional mutual TLS) ──►  knowledge service ──► Cohere (embeddings)
                                                              │
                                                              ▼
                                                 PostgreSQL + pgvector (its own)
```

## How it works

1. **Index.** The caller sends a repository's files and the commit they come from.
2. **Chunk.** Go files are cut between top-level declarations (`func`, `type`, `var`, `const`,
   `import` at the start of a line), so a function stays whole. Other files are cut by lines,
   preferring blank lines, with a small overlap when a long block must be split.
3. **Embed.** Chunks become 1024-number vectors with Cohere's `embed-v5.0-pro`
   (queries use `embed-v5.0-fast`, which shares its embedding space).
4. **Store.** Chunks and vectors replace the repo's previous index in one transaction.
5. **Search.** The query is matched by vector similarity and by keywords (identifiers are split,
   so `CohereEmbedder` also matches "cohere" and "embedder"); the two rankings are merged with
   reciprocal rank fusion. Everything is filtered to the caller's tenant and repo.

## Code map

| Package | What it does |
|---|---|
| `api` | The HTTP endpoints, request checks, error responses, request IDs and logging |
| `auth` | Verifies the HS256 tokens and enforces the `index` / `search` scopes |
| `chunk` | Splits files into chunks and text into search words |
| `embed` | The Cohere client, with batching and rate-limit retries |
| `store` | PostgreSQL + pgvector: migrations, storing and searching |
| `config` | Reads settings from the environment and wires the beans |
| `tls` | The `devcerts` command for development certificates |

## Run it

```
cp .env.example .env       # POSTGRES_PASSWORD, COHERE_API_KEY, JWT_SECRET
docker compose up -d --build
curl http://127.0.0.1:8081/readyz
```

Without Docker (needs JDK 21): `./mvnw -pl knowledge package` (from the repo root), then `java -jar knowledge/target/pullwise-knowledge.jar`
with `DATABASE_URL`, `COHERE_API_KEY` and `JWT_SECRET` set.

Mutual TLS: `java -jar knowledge/target/pullwise-knowledge.jar devcerts -out certs`, then set the `TLS_*`
variables (see `.env.example` in the repo root).

## Settings

| Variable | Default | Meaning |
|---|---|---|
| `DATABASE_URL` | required | `postgres://user:pass@host:5432/db?sslmode=...` (or a `jdbc:postgresql://` URL) |
| `COHERE_API_KEY` | required | Cohere API key |
| `JWT_SECRET` | required | At least 32 bytes; the same value as PullWise's `KNOWLEDGE_JWT_SECRET` |
| `ADDR` | `:8081` | Listen address |
| `DATABASE_SCHEMA` | (public) | Keep the tables in their own schema when sharing a database |
| `JWT_ISSUER` / `JWT_AUDIENCE` | `pullwise` / `pullwise-knowledge` | Expected token issuer and audience |
| `TLS_CERT_FILE`, `TLS_KEY_FILE` | off | Serve HTTPS (TLS 1.3) |
| `TLS_CLIENT_CA_FILE` | off | Also require client certificates signed by this CA (mutual TLS) |

## Test

```
./mvnw -pl knowledge test
```

The PostgreSQL tests run only when `TEST_DATABASE_URL` points at a pgvector database whose
name ends in `_test` (it gets wiped). A throwaway one:
`docker run -d -e POSTGRES_PASSWORD=test -e POSTGRES_DB=knowledge_test -p 127.0.0.1:55433:5432 pgvector/pgvector:pg18`,
then `TEST_DATABASE_URL=postgres://postgres:test@127.0.0.1:55433/knowledge_test?sslmode=disable`.

## Differences from the Go version

- Go files are split by looking for declaration keywords at the start of a line instead of
  with Go's parser. This works for formatted (`gofmt`) code; a file with no declarations is
  cut by lines.
- Chunk sizes count characters, not UTF-8 bytes. The API's size limits still count bytes.
