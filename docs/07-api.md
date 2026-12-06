# 07 — API

Source: plan §11, §6.2. Labels: see [01-requirements](01-requirements.md#labels).

## Conventions

- REST + JSON, unversioned for the MVP [E §11].
- One Spring Boot process serves everything at `http://localhost:8080` — no gateway, no `/internal/**` routes
  (these were part of the microservices plan; see [ADR-0007](adr/0007-single-module-app.md)).
- Errors use RFC 9457 `application/problem+json` with a stable `code` [E §13].
- Ids are UUIDs. Times are ISO-8601 UTC.
- **Auth:** `JWT` = admin bearer token · `Token` = assistant token.
- **Tenant:** never accepted from an external caller. "from JWT" = `org_id` claim; "from token" = org of the assistant the token belongs to [E §11].

JWT claims [R]: `sub` (user id), `org_id`, `role`, `iss`, `iat`, `exp` (1 hour). HS256 with a ≥ 256-bit secret from `JWT_SECRET`.

## Endpoints

16, all external — as built, there is no internal/service-to-service API.

| Module | Method | Path | Purpose | Auth | Tenant |
|---|---|---|---|---|---|
| identity | POST | `/api/auth/register` | Create org + admin, return JWT | Public | creates one |
| identity | POST | `/api/auth/login` | Return JWT | Public | — |
| identity | GET | `/api/me` | Current user + org name | JWT | from JWT |
| knowledge | POST | `/api/documents` | Upload PDF (multipart), returns 202 | JWT | from JWT |
| knowledge | GET | `/api/documents` | List documents + limit usage | JWT | from JWT |
| knowledge | GET | `/api/documents/{id}` | One document's status/details | JWT | from JWT; 404 if other org |
| knowledge | DELETE | `/api/documents/{id}` | Delete document + chunks + file | JWT | from JWT |
| knowledge | POST | `/api/documents/{id}/reprocess` | Re-run a `FAILED` or `READY` document | JWT | from JWT |
| assistant | GET | `/api/assistant` | Assistant config + URL (creates the row on first call) | JWT | from JWT |
| assistant | PATCH | `/api/assistant` | Update display name / welcome text / demo mode | JWT | from JWT |
| assistant | POST | `/api/assistant/regenerate-token` | New token; old one invalid at once | JWT | from JWT |
| assistant | GET | `/api/assistant/embed-code` | iframe (+ optional script) snippet | JWT | from JWT |
| assistant | GET | `/api/usage` | Counts by outcome, last 7 / 30 days | JWT | from JWT |
| assistant | GET | `/api/public/assistant/{token}` | Display name + welcome text for the widget | Token (path) | from token |
| assistant | POST | `/api/ask` | Answer a visitor question | Token | from token |
| assistant | GET | `/a/{token}` | Chat page (static HTML/JS) | Token (path) | from token |

There is no `PUT /api/documents/{id}` (replace-in-place) — known limitation; delete and re-upload instead.

**Token in a path** [E §3] + [R]: the iframe URL must carry the token because it works without login. That is acceptable: the token is public by design (anyone who sees the embed code sees it) and only grants "ask questions". It is opaque, revocable and rate-limited, never unlocks admin APIs, and is masked after 6 characters in logs.

## Examples

### Register — `POST /api/auth/register`

```json
// request
{"organizationName": "Riverside University", "email": "admin@riverside.edu", "password": "S3cure!pass"}
// 201
{"accessToken": "eyJhbGciOi...", "expiresIn": 3600,
 "organization": {"id": "5b0c…", "name": "Riverside University"}}
```

### Login — `POST /api/auth/login`

```json
// request
{"email": "admin@riverside.edu", "password": "S3cure!pass"}
// 200
{"accessToken": "eyJhbGciOi...", "expiresIn": 3600}
```

### Upload — `POST /api/documents` (multipart field `file`)

```json
// 202
{"id": "9a1f…", "filename": "Scholarship_Rules.pdf", "sizeBytes": 482113, "pageCount": 12,
 "status": "PROCESSING", "limits": {"documentsUsed": 3, "documentsMax": 10}}
```

### List — `GET /api/documents`

```json
{"documents": [{"id": "9a1f…", "filename": "Scholarship_Rules.pdf", "pageCount": 12, "sizeBytes": 482113,
                "status": "READY", "chunkCount": 31, "errorCode": null, "uploadedAt": "2026-12-04T10:12:00Z"}],
 "limits": {"documentsUsed": 3, "documentsMax": 10, "maxPages": 20, "maxSizeBytes": 10485760}}
```

### Embed code — `GET /api/assistant/embed-code`

```json
{"assistantUrl": "http://localhost:8080/a/kX9…",
 "iframe": "<iframe src=\"http://localhost:8080/a/kX9…\" width=\"380\" height=\"560\" style=\"border:0\" title=\"Riverside Assistant\"></iframe>",
 "script": "<script src=\"http://localhost:8080/widget.js\" data-assistant=\"kX9…\" async></script>"}
```

`script` is present only if the JS loader (FR-27) is built.

### Ask — `POST /api/ask`

```json
// request
{"assistantToken": "kX9…",
 "question": "I'm in year 2 with a 3.6 GPA and a sports scholarship. Am I eligible for the merit scholarship?",
 "sessionId": "c1d2…", "includeTrace": true}
// 200
{"answer": "Yes — you appear eligible … the merit award is reduced.",
 "outcome": "ANSWERED",
 "references": [{"document": "Scholarship_Rules.pdf", "page": 4}, {"document": "Scholarship_Rules.pdf", "page": 6}],
 "trace": {
   "path": "decision",
   "questionType": "MULTI_CONDITION_DECISION",
   "facts": {"yearOfStudy": 2, "gpa": 3.6, "hasSportsScholarship": true},
   "decisions": [{"key": "gpa_ok", "type": "BOOLEAN", "instructions": "Does the GPA meet the minimum?",
                  "status": "DECIDED", "value": "TRUE", "confidence": 1.0, "adapter": "rule", "detail": null,
                  "sources": ["Scholarship_Rules.pdf p.4"]}],
   "combine": "ALL_OF(year_ok, gpa_ok, stacking != NOT_ALLOWED)",
   "verdict": "ELIGIBLE",
   "reasons": ["gpa_ok: DECIDED TRUE", "year_ok: DECIDED TRUE", "stacking: DECIDED REDUCED"],
   "stageMs": {"understand": 2100, "retrieveAndDecide": 510, "explain": 2600}}}
```

This is the exact shape of `AskController.AskResponse` and `DecisionTrace` — there is no separate top-level
`decision`/`verdict`/`confidence` field; the verdict and confidence live inside `trace`. `trace` is omitted from
the JSON entirely (not `null` — left out, `@JsonInclude(NON_NULL)`) unless `includeTrace=true` **and** the
assistant has demo mode on. Not-in-KB answers return 200 with `"outcome": "UNANSWERED"` and empty `references`.

### Usage — `GET /api/usage?days=30`

```json
{"from": "2026-11-04", "to": "2026-12-03",
 "asked": 42, "answered": 31, "unanswered": 7, "needsReview": 3, "errors": 1}
```

## Error contract

```json
{"type": "https://decisiondesk.local/errors/pdf-page-limit-exceeded",
 "title": "PDF has too many pages",
 "status": 422,
 "code": "PDF_PAGE_LIMIT_EXCEEDED",
 "detail": "Scholarship_Rules.pdf has 24 pages; the limit is 20.",
 "traceId": "7f3c…"}
```

No stack traces, SQL or file paths in responses (`server.error.include-stacktrace=never`) [R].

## Error codes

As built, in `com.decisiondesk.common.web.ErrorCode` — every HTTP error response's `code` field is one of these:

| Brief §13 case | HTTP | `code` | Label |
|---|---|---|---|
| Invalid PDF | 422 | `PDF_INVALID`, `PDF_ENCRYPTED`, `PDF_EMPTY`, `UNSUPPORTED_FILE_TYPE` | [E] |
| Size limit | 413 | `PDF_SIZE_LIMIT_EXCEEDED` | [E] |
| Page limit | 422 | `PDF_PAGE_LIMIT_EXCEEDED` | [E] |
| Document limit | 409 | `DOCUMENT_LIMIT_REACHED` | [E] |
| Duplicate document | 409 | `DOCUMENT_DUPLICATE` | [I] |
| Document in a state that doesn't allow the action (e.g. reprocess while `PROCESSING`) | 409 | `DOCUMENT_STATE_CONFLICT` | [I] |
| Unknown / other org's document | 404 | `DOCUMENT_NOT_FOUND` | [I] |
| Invalid assistant token | 401 | `ASSISTANT_TOKEN_INVALID` | [E] |
| Missing / invalid / expired JWT | 401 | `AUTH_TOKEN_INVALID` | [I] |
| Wrong email or password | 401 | `INVALID_CREDENTIALS` | [I] |
| Email taken | 409 | `EMAIL_ALREADY_REGISTERED` | [I] |
| Bad input (e.g. password < 8 chars) | 400 | `VALIDATION_FAILED` | [I] |
| Empty question | 400 | `QUESTION_EMPTY` | [E] |
| Question too long | 400 | `QUESTION_TOO_LONG` | [R] |
| No relevant knowledge | 200 | outcome `UNANSWERED` (not an error) | [E] |
| LLM unreachable | 503 | `LLM_UNAVAILABLE` | [E] |
| Decision model (Laya) unreachable | 200, outcome `NEEDS_REVIEW`, with the relevant policy text — not an HTTP error | — (`Verdict.UNAVAILABLE` in `DecisionPipeline`, not a separate `ErrorCode`) | [E] |
| Document processing failure | document `status=FAILED` + `error_code` column (polled via `GET /api/documents/{id}`, not a live response) | `DOCUMENT_PROCESSING_FAILED`, `PDF_NO_TEXT` | [E] |
| Rate limit | 429 | `RATE_LIMITED` | [R] |
| Other (not found, wrong method, unsupported media type, forbidden, unexpected) | 404 / 405 / 415 / 403 / 500 | `NOT_FOUND`, `METHOD_NOT_ALLOWED`, `UNSUPPORTED_MEDIA_TYPE`, `ACCESS_DENIED`, `INTERNAL_ERROR` | [I] |

No `DECISION_INVALID` or `INTERNAL_KEY_INVALID` — those belonged to the planned `/internal/**` routes, which were
never built (there is no internal API to validate a request against or to key-check).
