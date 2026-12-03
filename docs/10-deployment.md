# 10 — Deployment

Source: plan §3 (D20), §4, §14 (M1, M9). Labels: see [01-requirements](01-requirements.md#labels).

Local run with **Docker Compose** is the target [C]; the brief requires local setup, and cloud deployment is optional [E §16]. Nothing here exists yet: the Compose file, Dockerfiles and `.env.example` are built in milestone M1.

## Topology

```mermaid
flowchart LR
  B["Browser<br/>dashboard, or external site with the iframe"] -->|"http://localhost:8080"| GW

  subgraph compose["docker compose (one host)"]
    subgraph published["Published port"]
      GW["api-gateway :8080"]
    end
    subgraph private["Private network (not published)"]
      FE["frontend :80<br/>nginx, static files"]
      ID["identity-service :8081"]
      KN["knowledge-service :8082"]
      AS["assistant-service :8083"]
      DE["decision-service :8084"]
      PG[("postgres :5432<br/>pgvector/pgvector:pg17")]
      OL[("ollama :11434<br/>qwen3:8b, nomic-embed-text")]
      LA[("laya :8000<br/>laya-serve")]
    end
    subgraph volumes["Named volumes"]
      V1[(pgdata)]
      V2[(pdf-files)]
      V3[(ollama-models)]
      V4[(laya-models)]
    end
  end

  GW --> FE
  GW --> ID
  GW --> KN
  GW --> AS
  AS --> KN
  AS --> DE
  AS --> OL
  KN --> OL
  DE --> LA
  ID --> PG
  KN --> PG
  AS --> PG
  PG --- V1
  KN --- V2
  OL --- V3
  LA --- V4
```

Source: [diagrams/deployment.mmd](diagrams/deployment.mmd)

Only the gateway publishes a port. Postgres, Ollama and Laya stay on the private network; Ollama and `laya-serve` have no authentication of their own [R]. For local debugging, a `docker-compose.override.yml` may publish 5432 [R].

## Containers

| Service | Image / build | Port | Volume | Depends on (healthy) |
|---|---|---|---|---|
| `postgres` | `pgvector/pgvector:pg17` | 5432 | `pgdata`; `docker/postgres/init.sh` | — |
| `ollama` | `ollama/ollama` | 11434 | `ollama-models` | — |
| `ollama-init` | `ollama/ollama`, one-shot: `ollama pull qwen3:8b && ollama pull nomic-embed-text` with `OLLAMA_HOST=ollama:11434` | — | — | `ollama` |
| `laya` | built from `infra/laya/Dockerfile` (`pip install "laya[serve]"`, runs `laya-serve`) | 8000 | `laya-models` | — |
| `identity-service` | `eclipse-temurin:25-jre` + jar | 8081 | — | `postgres` |
| `knowledge-service` | `eclipse-temurin:25-jre` + jar | 8082 | `pdf-files` → `/data/files` | `postgres`, `ollama-init` (completed) |
| `decision-service` | `eclipse-temurin:25-jre` + jar | 8084 | — | `laya` |
| `assistant-service` | `eclipse-temurin:25-jre` + jar | 8083 | — | `postgres`, `knowledge-service`, `decision-service`, `ollama-init` (completed) |
| `frontend` | `nginx:alpine` + Vite build | 80 | — | — |
| `api-gateway` | `eclipse-temurin:25-jre` + jar | **8080 (published)** | — | all services, `frontend` |

Java images are multi-stage builds: Maven + JDK 25 to build, `eclipse-temurin:25-jre` to run, as a non-root user [R].

## Health checks and start order [R]

| Service | Health check |
|---|---|
| `postgres` | `pg_isready -U $POSTGRES_USER` |
| `ollama` | `ollama list` |
| `laya` | an HTTP probe on `laya-serve` (endpoint confirmed in the day-1 spike) |
| Spring services | `GET /actuator/health` = `UP` (needs `curl` or `wget` in the runtime image) |

Compose `depends_on` uses `condition: service_healthy`, and `condition: service_completed_successfully` for `ollama-init`, so services start only when their dependencies are ready.

`infra/laya/Dockerfile` (sketch; confirm the checkpoint name and bind-address flag in the spike):

```dockerfile
FROM python:3.12-slim
RUN pip install --no-cache-dir "laya[serve]"
EXPOSE 8000
CMD ["laya-serve"]
```

## Configuration (`.env.example`) [R]

| Variable | Example | Used by |
|---|---|---|
| `POSTGRES_USER`, `POSTGRES_PASSWORD`, `POSTGRES_DB` | `postgres`, `change-me`, `decisiondesk` | postgres |
| `IDENTITY_DB_PASSWORD`, `KNOWLEDGE_DB_PASSWORD`, `ASSISTANT_DB_PASSWORD` | `change-me` | postgres init, each service |
| `JWT_SECRET` | 32+ random bytes, base64 | gateway, all services |
| `INTERNAL_API_KEY` | random string | assistant, knowledge, decision |
| `ASSISTANT_TOKEN_ENC_KEY` | 32 random bytes, base64 (AES-256-GCM) | assistant |
| `OLLAMA_BASE_URL` | `http://ollama:11434` | knowledge, assistant |
| `OLLAMA_CHAT_MODEL` | `qwen3:8b` | assistant |
| `OLLAMA_EMBEDDING_MODEL` | `nomic-embed-text` | knowledge |
| `EMBEDDING_DIMENSIONS` | `768` | knowledge (must match `vector(768)`) |
| `SYSTEM1_BASE_URL` | `http://laya:8000` | decision |
| `SYSTEM1_MODEL` | Laya checkpoint name | decision |
| `PUBLIC_BASE_URL` | `http://localhost:8080` | assistant (assistant URL, embed code) |
| `CORS_DASHBOARD_ORIGIN` | `http://localhost:8080` | gateway |

`.env` is git-ignored; only `.env.example` is committed [E §15].

## Hardware [I]

| Component | Approx. need |
|---|---|
| `qwen3:8b` (Ollama default quantisation) | ~5 GB download; ~6–8 GB RAM/VRAM while loaded |
| `nomic-embed-text` | ~0.3 GB |
| Laya (421M parameters) | ~1–2 GB RAM |
| Postgres + 5 JVMs + nginx | ~3 GB RAM |
| **Recommended host** | **16 GB RAM, ~20 GB free disk; a GPU is optional but makes answers much faster** |

GPU notes [R]:

- Linux / Windows (WSL2) with NVIDIA: add a GPU reservation to the `ollama` service (`deploy.resources.reservations.devices`).
- macOS: Docker cannot use the Apple GPU. Run Ollama natively on the host and set `OLLAMA_BASE_URL=http://host.docker.internal:11434`; drop the `ollama` and `ollama-init` services via a Compose profile.

## Run (placeholder — available after M1)

```bash
cp .env.example .env          # fill in secrets
docker compose up -d --build  # first run downloads ~6 GB of models
docker compose ps             # wait until everything is healthy
./test-data/seed.sh           # registers both orgs, uploads PDFs, prints assistant URLs
```

Then open `http://localhost:8080` (dashboard) and `http://localhost:8080/demo-site.html` (external page with the embedded assistant).

Definition of done for M9 [R]: fresh clone → `.env` → `docker compose up` → seed script → working demo in under 10 minutes (plus the one-time model download).

## Today (skeleton)

```bash
mvn spring-boot:run      # http://localhost:8080/api/info, /actuator/health
mvn clean verify
```

## Production path (not in the MVP)

Kubernetes + Helm with autoscaling · managed PostgreSQL with pgvector · object storage (S3/MinIO) for PDFs · secrets from a vault/KMS · mTLS between services · GPU node pool for Ollama/Laya, or a hosted model behind the same ports · event-driven ingestion with an outbox ([ADR-0006](adr/0006-no-message-broker.md)) · centralised logs and OpenTelemetry tracing.
