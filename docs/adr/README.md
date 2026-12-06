# Architecture Decision Records

Each ADR records one key decision: context, decision, alternatives and consequences. Labels follow [01-requirements](../01-requirements.md#labels).

| ADR | Decision | Status |
|---|---|---|
| [0001](0001-microservices.md) | Lean microservices (4 services + gateway), Modulith fallback | Superseded by [0007](0007-single-module-app.md) |
| [0002](0002-pgvector.md) | PostgreSQL + pgvector, schema per service, explicit SQL retrieval | Accepted; schema-per-service amended by [0007](0007-single-module-app.md) |
| [0003](0003-tenancy-shared-tables.md) | Shared tables with `organization_id` for tenant isolation | Accepted |
| [0004](0004-system1-laya.md) | Laya as the System 1 model behind a `/v1/systemone` adapter | Accepted |
| [0005](0005-local-ollama-models.md) | Local Ollama models: `qwen3:8b` chat, `nomic-embed-text` (768) | Accepted; supersedes the plan's OpenAI choice |
| [0006](0006-no-message-broker.md) | No message broker; in-process async ingestion | Accepted |
| [0007](0007-single-module-app.md) | Collapse to a single Spring Boot module (the Modulith fallback, taken) | Accepted |

New ADRs: copy the structure of an existing one, take the next number, and add a row here.
