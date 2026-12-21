# PullWise (Java / Spring Boot)

PullWise is an AI pull-request reviewer and mentor. Paste a GitHub pull request; it reviews the
change with static analysis and an LLM, explains each finding, and answers questions about the
repository.

This repository is the backend, written in **Java 21 and Spring Boot 3**. It is a rewrite of the
original Go backend and keeps the same API, so the existing React frontend works unchanged.

| Module | What it is |
|---|---|
| [`knowledge`](knowledge/README.md) | Indexes a repository's code (chunking, Cohere embeddings, PostgreSQL + pgvector) and finds the code related to a change or a question |
| [`backend`](backend/README.md) | The reviewer: GitHub sign-in, PR fetching, static analysis, AI review, "ask about this repo", the REST API |

```
React frontend (Vercel) ──► backend ── signed token (+ optional mutual TLS) ──► knowledge ──► Cohere
                               │                                                  │
                               ▼                                                  ▼
                           PostgreSQL                                  PostgreSQL + pgvector
```

## Build and test

Needs JDK 21 (or use Docker). From the repo root:

```
./mvnw test        # all modules
./mvnw -pl knowledge test
./mvnw -pl backend test
```

## Run

```
cp .env.example .env       # fill in the secrets
docker compose up -d --build
```
