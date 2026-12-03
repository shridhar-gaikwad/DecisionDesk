# ADR-0003: Shared tables with `organization_id` for tenant isolation

- **Status:** Accepted
- **Date:** 2026-12-03
- **Label:** [C] Constraint (shared tables + `organization_id`); enforcement layers [I] + [R]
- **Plan reference:** §3 D4–D6; §6

## Context

Each organization must have one isolated knowledge base and assistant; cross-org retrieval must be impossible and isolation must be explicitly tested [E §1, §11]. The MVP has 2–3 days and expects many small tenants (≤ 10 PDFs each).

## Decision

- Every tenant-owned table has a mandatory `organization_id`; tables are shared by all tenants inside each service schema.
- The tenant id comes **only** from a server-validated credential: the `org_id` claim of a signed JWT (admins) or the org of the assistant whose token hash matches (visitors). No external endpoint accepts `organizationId` as input.
- `TenantContext` is an explicit parameter to every use case and repository method; repositories expose only `…AndOrganizationId` methods; vector SQL has a fixed `WHERE organization_id = :orgId`.
- Another org's id returns **404**, never 403.
- `TenantIsolationIT` (T1–T15) is mandatory. PostgreSQL RLS is an optional second wall.

## Alternatives considered

| Option | Why not |
|---|---|
| Database per tenant | Dynamic datasources and per-tenant migrations; too much for the MVP |
| Schema per tenant | Hibernate multi-tenant provider, Flyway per schema, many vector indexes |
| Tenant id from the request (header/body) | Trivially spoofable |

## Consequences

- **Positive:** simple; one HNSW index; tenant filter and vector search in one query; scales to many small tenants.
- **Negative:** one missed filter leaks data. Isolation depends on code discipline.
- **Mitigations:** repository-only data access; no `findById` on tenant tables; isolation suite on every build; optional RLS with `SET LOCAL app.org_id` and a non-owner role; cache keys include `orgId`.
