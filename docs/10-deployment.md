# 10 — Deployment

Source: plan §3 (D20), §4, §14 (M1, M9). Labels: see [01-requirements](01-requirements.md#labels).

Local run with **Docker Compose** is the target [C]; the brief requires local setup, and cloud deployment is
optional [E §16]. **As built:** the app collapsed to a single Spring Boot module ([ADR-0007](adr/0007-single-module-app.md)),
so there is one application container instead of five, and no gateway — the Compose file, `Dockerfile` and
`.env.example` at the repo root reflect that.

## Topology

```mermaid
flowchart LR
  B["Browser<br/>dashboard, or external site with the iframe"] -->|"http://localhost:8080"| APP

  subgraph compose["docker compose (one host)"]
    subgraph published["Published port"]
      APP["app :8080<br/>one Spring Boot process:<br/>dashboard + identity + knowledge + assistant + decision"]
    end
    subgraph private["Private network (not published)"]
      PG[("postgres :5432<br/>pgvector/pgvector:pg17")]
      OL[("ollama :11434<br/>qwen3:8b, nomic-embed-text")]
      LA[("laya :8000<br/>laya-serve")]
    end
    subgraph volumes["Named volumes"]
      V1[(pgdata)]
      V2[(pdf-files)]
      V3[(decisiondesk-ollama-models)]
      V4[(decisiondesk-laya-models)]
    end
  end

  APP --> PG
  APP --> OL
  APP --> LA
  PG --- V1
  APP --- V2
  OL --- V3
  LA --- V4
```

Source: [diagrams/deployment.mmd](diagrams/deployment.mmd)

Only `app` publishes a port. Postgres, Ollama and Laya stay on the private compose network; Ollama and
`laya-serve` have no authentication of their own [R].

## Containers

| Service | Image / build | Port | Volume | Depends on (healthy) |
|---|---|---|---|---|
| `postgres` | `pgvector/pgvector:pg17` | 5432 (private) | `pgdata` | — |
| `ollama` | `ollama/ollama:latest` | 11434 (private) | `decisiondesk-ollama-models` | — |
| `ollama-init` | `ollama/ollama:latest`, one-shot: `ollama pull $OLLAMA_CHAT_MODEL && ollama pull $OLLAMA_EMBEDDING_MODEL` | — | — | `ollama` |
| `laya` | built from `./scripts/spike/laya` (`pip install "laya[serve]"`, runs `laya-serve`) | 8000 (private) | `decisiondesk-laya-models` | — |
| `app` | built from the root `Dockerfile` (multi-stage) | **8080 (published)** | `pdf-files` → `/data/pdf-files` | `postgres`, `ollama-init` (completed), `laya` |

The root `Dockerfile` is a multi-stage build: `eclipse-temurin:25-jdk` + the Maven wrapper (`./mvnw`) to build the
jar, `eclipse-temurin:25-jre` to run it as a non-root user, with `curl` added for its own health check [R].

## Health checks and start order [R]

| Service | Health check |
|---|---|
| `postgres` | `pg_isready -U $DB_USERNAME` |
| `ollama` | `ollama list` |
| `laya` | `python3 -c "urllib.request.urlopen('http://localhost:8000/health')"` (no extra tool needed in the `python:3.12-slim` image) |
| `app` | `curl -fs http://localhost:8080/actuator/health/readiness` |

Compose `depends_on` uses `condition: service_healthy`, and `condition: service_completed_successfully` for
`ollama-init`, so `app` starts only once Postgres, Laya and the model pull are ready.

## Configuration (`.env.example`)

Every variable the app reads is listed, with defaults, in [`.env.example`](../.env.example) at the repo root —
copy it to `.env` and fill in the three secrets with no default (`DB_PASSWORD`, `JWT_SECRET`,
`ASSISTANT_TOKEN_KEY`). `docker-compose.yml` fails fast with a clear message if any of the three is missing
(Compose's `${VAR:?message}` syntax). `.env` is git-ignored; only `.env.example` is committed [E §15].

## Hardware [I]

| Component | Approx. need |
|---|---|
| `qwen3:8b` (Ollama default quantisation) | ~5 GB download; ~6–8 GB RAM/VRAM while loaded |
| `nomic-embed-text` | ~0.3 GB |
| Laya (421M parameters) | ~1–2 GB RAM |
| Postgres + one JVM | ~2 GB RAM |
| **Recommended host** | **16 GB RAM, ~20 GB free disk; a GPU is optional but makes answers much faster** |

Developed and tested throughout on a CPU-only Ryzen 5, 16 GB RAM host — no GPU required, just slower per-answer
latency than the figures above assume.

GPU notes [R]:

- Linux / Windows (WSL2) with NVIDIA: add a GPU reservation to the `ollama` service (`deploy.resources.reservations.devices`).
- macOS: Docker cannot use the Apple GPU. Run Ollama natively on the host and set `OLLAMA_BASE_URL=http://host.docker.internal:11434`
  for the `app` service, dropping the `ollama` and `ollama-init` services.

## Run

```bash
cp .env.example .env            # fill in DB_PASSWORD, JWT_SECRET, ASSISTANT_TOKEN_KEY
docker compose up -d --build    # first run downloads ~6 GB of models
docker compose ps               # wait until every service is healthy
```

Then open `http://localhost:8080` for the admin dashboard, register an organization, and upload PDFs from there.
`sample-data/seed.ps1` can seed two demo organizations and sample questions against a running instance (see
[sample-data/README.md](../sample-data/README.md)); it currently targets a locally-run (non-Docker) backend on
`localhost:8080`, which is the same URL `docker compose up` ends up serving.

## Local (non-Docker) run

This is how the app was actually developed and tested session to session: Postgres and Ollama run natively on
the host, Laya runs in its own container (`scripts/spike/compose.yml`), and the app runs via Maven:

```bash
./mvnw spring-boot:run      # http://localhost:8080/api/info, /actuator/health
./mvnw clean verify
```

## Production path (not in the MVP)

Kubernetes + Helm with autoscaling · managed PostgreSQL with pgvector · object storage (S3/MinIO) for PDFs ·
secrets from a vault/KMS · GPU node pool for Ollama/Laya, or a hosted model behind the same ports ·
centralised logs and OpenTelemetry tracing · splitting a module back out into its own service, behind the same
port/interface it already uses in-process, if it ever needs to scale independently
([ADR-0007](adr/0007-single-module-app.md)).
