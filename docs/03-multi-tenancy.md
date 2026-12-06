# 03 — Multi-tenancy

Source: plan §6, §3 (D4–D6). Labels: see [01-requirements](01-requirements.md#labels). Decision record: [ADR-0003](adr/0003-tenancy-shared-tables.md).

## Requirement [E §1, §11]

Each organization has exactly one isolated knowledge base and one assistant. Org A's data is never used for Org B. Cross-org document retrieval must be impossible, and isolation must be explicitly tested.

## Strategy

**Shared tables with a mandatory `organization_id` column** [C]. The tenant id always comes from a server-validated credential, and every query includes it. PostgreSQL Row-Level Security is an optional second wall [R].

| Strategy | Isolation | MVP effort | pgvector fit | Verdict |
|---|---|---|---|---|
| Database per tenant | Strongest | High: dynamic datasources, per-tenant migrations | One index per DB | Rejected |
| Schema per tenant | Strong | Medium-high: Hibernate multi-tenant provider, Flyway per schema | Many indexes | Rejected |
| **Shared tables + `organization_id`** | Good when enforced in code + tests (+ RLS) | Low | One HNSW index; tenant filter in the same query | **Chosen** |

Note: the build uses **one schema** (not one per service — [ADR-0007](adr/0007-single-module-app.md) amended
[ADR-0002](adr/0002-pgvector.md)'s original per-service-schema decision). That was always a data-ownership
concern, separate from tenancy either way: inside the one schema, tenants share tables.

## How the tenant is resolved

| Step | Admin request | Visitor request |
|---|---|---|
| Credential | `Authorization: Bearer <JWT>` | `assistantToken` in the `/api/ask` body; token in the path for `/a/{token}` and `/api/public/assistant/{token}` |
| Validation | Signature + expiry at the gateway, and again in the service (resource server) | SHA-256 of the token looked up in `assistant` where `status = 'ACTIVE'` |
| Tenant id | `org_id` claim of the signed JWT | `assistant.organization_id` from the lookup |
| Holder | `TenantContext(orgId, principalId, principalType = ADMIN)` built by a security filter | `TenantContext(orgId, assistantId, principalType = ASSISTANT)` |
| Propagation | `orgId` passed as a plain method argument (`TenantContext`) to `RetrievalService`/`DecisionPipeline` — an in-process call, no network boundary, no internal-auth header to check | Same |
| Reaches | `/api/documents`, `/api/assistant`, `/api/usage`, `/api/me` | `/api/ask`, `/api/public/assistant/{token}`, `/a/{token}` only |

`TenantContext` is passed as an **explicit method parameter** down to repositories [R]. Avoid `ThreadLocal`: ingestion and decisions run on virtual threads. If an implicit holder is ever needed, use Java 25 `ScopedValue`.

**Rule:** no external endpoint accepts `organizationId` from a body, query string or path. A document id in a path is always loaded with `findByIdAndOrganizationId(id, ctx.orgId())`. A miss returns **404, not 403**, so callers cannot learn that another org's id exists [R].

## Enforcement layers (defence in depth)

| # | Layer | Mechanism | Label |
|---|---|---|---|
| 1 | Authentication | Two Spring Security filter chains. Admin routes accept only signed JWTs. Visitor routes accept only the assistant token. An assistant token on an admin route fails because it is not a JWT | [E §11] |
| 2 | Service | Every use case takes `TenantContext` as its first parameter. No method loads tenant data without it | [R] |
| 3 | Repository | Spring Data methods are always `…AndOrganizationId(…)`. Vector/full-text SQL has `WHERE organization_id = :orgId` as a fixed part of the statement, never an optional filter | [I] |
| 4 | Database (optional) | RLS on `document`, `document_chunk`, `question_log`: policy `organization_id = current_setting('app.org_id')::uuid`, set with `SET LOCAL` per transaction; app connects as a non-owner role | [R] |
| 5 | Storage | Files under `{orgId}/{documentId}.pdf` on a volume no HTTP route serves. No download endpoint in the MVP | [E §11] |
| 6 | AI | Only chunks retrieved under the org filter enter the LLM prompt and the System 1 state, so a prompt can never contain another org's data | [I] |
| 7 | Tests | `TenantIsolationIT` (T1–T15 in [09-testing](09-testing.md)) runs on every build | [E §11] |

RLS sketch [R]:

```sql
ALTER TABLE document_chunk ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON document_chunk
  USING (organization_id = current_setting('app.org_id')::uuid);
-- at the start of each transaction:
SET LOCAL app.org_id = '<orgId from TenantContext>';
```

## Tenant-scoped resources

| Resource | Scoping |
|---|---|
| Organization | `POST /api/auth/register` creates `organization` + `app_user (ADMIN)` in one transaction |
| User → org | `app_user.organization_id`; one org per user in the MVP |
| Knowledge base | Implicit: 1:1 with the org, so no `knowledge_base` table [I] |
| Documents | `document.organization_id` + file path prefix; dedup unique on `(organization_id, sha256)`, so the same file in two orgs is fine |
| Vector search | `document_chunk.organization_id`, denormalised from `document` so the vector query needs no join |
| Assistant | One row per org (unique `organization_id`) |
| Question log, usage | `question_log.organization_id`; `/api/usage` aggregates by org |
| Decision traces | Not persisted at all (see [06-database](06-database.md)); built per-request from that request's own `orgId`-scoped retrieval, never stored or looked up across tenants |
| Caches | Every cache key includes `orgId` (token cache, any retrieval cache) |

## Pitfalls to avoid

- Caching retrieval results by question text alone. The key must include `orgId`.
- An LLM system prompt or few-shot example that contains a real org's content. Use synthetic examples only.
- Losing the logging context (`orgId`, `traceId` in MDC) after an async hand-off, or logging with the wrong one. Copy the context explicitly into the task.
- Returning 403 for another org's id. Return 404.
- Trusting an `orgId` sent by the widget's JavaScript.
- A "find by id" repository method without the org parameter. Code review rule: such methods must not exist for tenant tables.
- pgvector HNSW with a selective tenant filter can return fewer than k rows. See [06-database](06-database.md#vector-search-and-the-tenant-filter).
