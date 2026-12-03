# 07 — API

Source: plan §11, §6.2. Labels: see [01-requirements](01-requirements.md#labels).

## Conventions

- REST + JSON, unversioned for the MVP; OpenAPI + Swagger UI via springdoc on each service [E §11] + [R].
- All external calls go through the gateway at `http://localhost:8080`. `/internal/**` is never routed [R].
- Errors use RFC 9457 `application/problem+json` with a stable `code` [E §13].
- Ids are UUIDs. Times are ISO-8601 UTC.
- **Auth:** `JWT` = admin bearer token · `Token` = assistant token · `Internal` = `X-Internal-Key` header.
- **Tenant:** never accepted from an external caller. "from JWT" = `org_id` claim; "from token" = org of the assistant the token belongs to [E §11].

JWT claims [R]: `sub` (user id), `org_id`, `role`, `iss`, `iat`, `exp` (1 hour). HS256 with a ≥ 256-bit secret from `JWT_SECRET`.

## Endpoints

17 external, 2 internal.

| Service | Method | Path | Purpose | Auth | Tenant |
|---|---|---|---|---|---|
| identity | POST | `/api/auth/register` | Create org + admin, return JWT | Public | creates one |
| identity | POST | `/api/auth/login` | Return JWT | Public | — |
| identity | GET | `/api/me` | Current user + org name | JWT | from JWT |
| knowledge | POST | `/api/documents` | Upload PDF (multipart), returns 202 | JWT | from JWT |
| knowledge | GET | `/api/documents` | List documents + limit usage | JWT | from JWT |
| knowledge | GET | `/api/documents/{id}` | One document's status/details | JWT | from JWT; 404 if other org |
| knowledge | PUT | `/api/documents/{id}` | Replace the file, keeping the slot | JWT | from JWT |
| knowledge | DELETE | `/api/documents/{id}` | Delete document + chunks + file | JWT | from JWT |
| knowledge | POST | `/api/documents/{id}/reprocess` | Retry a `FAILED` document | JWT | from JWT |
| knowledge | POST | `/internal/retrieve` | Org-filtered search | Internal | `orgId` in body, trusted caller only |
| assistant | GET | `/api/assistant` | Assistant config + URL (creates the row on first call) | JWT | from JWT |
| assistant | PATCH | `/api/assistant` | Update display name / welcome text / demo mode | JWT | from JWT |
| assistant | POST | `/api/assistant/regenerate-token` | New token; old one invalid at once | JWT | from JWT |
| assistant | GET | `/api/assistant/embed-code` | iframe (+ optional script) snippet | JWT | from JWT |
| assistant | GET | `/api/usage` | Counts by outcome, last 7 / 30 days | JWT | from JWT |
| assistant | GET | `/api/public/assistant/{token}` | Display name + welcome text for the widget | Token (path) | from token |
| assistant | POST | `/api/ask` | Answer a visitor question | Token | from token |
| assistant | GET | `/a/{token}` | Chat page (static HTML/JS) | Token (path) | from token |
| decision | POST | `/internal/decisions/evaluate` | Run typed decisions | Internal | `orgId` in body, for logging and limits |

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
 "decision": {"verdict": "ELIGIBLE", "confidence": 0.81},
 "trace": {
   "questionType": "MULTI_CONDITION_DECISION",
   "decisions": [{"key": "gpa_ok", "type": "BOOLEAN", "value": true, "confidence": 1.0, "status": "DECIDED",
                  "adapter": "rule", "latencyMs": 1, "source": "Scholarship_Rules.pdf p.4"}],
   "combination": "ALL_OF(year_ok, gpa_ok, stacking != NOT_ALLOWED)",
   "timingsMs": {"understand": 2100, "retrieve": 90, "decide": 420, "generate": 2600}}}
```

`trace` is returned only when `includeTrace=true` **and** the assistant has demo mode on. Not-in-KB answers return 200 with `"outcome": "UNANSWERED"` and empty `references`.

### Usage — `GET /api/usage?days=30`

```json
{"from": "2026-11-04", "to": "2026-12-03",
 "asked": 42, "answered": 31, "unanswered": 7, "needsReview": 3, "errors": 1}
```

### Internal — `POST /internal/retrieve` [R]

```json
// request (X-Internal-Key)
{"orgId": "5b0c…", "queries": ["merit scholarship minimum GPA"], "topK": 6}
// 200
{"chunks": [{"chunkId": "…", "documentId": "9a1f…", "filename": "Scholarship_Rules.pdf", "page": 4,
             "content": "Merit scholarships are open to …", "similarity": 0.71, "queryIndex": 0}]}
```

### Internal — `POST /internal/decisions/evaluate` [R]

```json
// request (X-Internal-Key)
{"orgId": "5b0c…",
 "decisions": [{"key": "gpa_ok", "type": "BOOLEAN", "instructions": "Does the applicant's GPA meet the policy's minimum GPA?",
                "state": {"policy": "… cumulative GPA of at least 3.5.", "facts": {"gpa": 3.6}}}]}
// 200
{"results": [{"key": "gpa_ok", "type": "BOOLEAN", "value": true, "confidence": 0.98,
              "probabilities": {"YES": 0.98, "NO": 0.02}, "status": "DECIDED", "adapter": "laya:<checkpoint>", "latencyMs": 240}]}
```

## Error contract

```json
{"type": "https://decisiondesk.local/errors/pdf-page-limit",
 "title": "PDF has too many pages",
 "status": 422,
 "code": "PDF_PAGE_LIMIT_EXCEEDED",
 "detail": "Scholarship_Rules.pdf has 24 pages; the limit is 20.",
 "traceId": "7f3c…"}
```

No stack traces, SQL or file paths in responses (`server.error.include-stacktrace=never`) [R].

## Error codes

| Brief §13 case | HTTP | `code` | User message | Label |
|---|---|---|---|---|
| Invalid PDF | 422 | `PDF_INVALID`, `PDF_ENCRYPTED`, `PDF_EMPTY`, `UNSUPPORTED_FILE_TYPE` | "This file isn't a readable PDF." | [E] |
| Size limit | 413 | `PDF_SIZE_LIMIT_EXCEEDED` | "Max 10 MB per PDF." | [E] |
| Page limit | 422 | `PDF_PAGE_LIMIT_EXCEEDED` | "Max 20 pages per PDF." | [E] |
| Document limit | 409 | `DOCUMENT_LIMIT_REACHED` | "You've reached 10 documents. Delete one to upload another." | [E] |
| Duplicate document | 409 | `DOCUMENT_DUPLICATE` | "This document is already in your knowledge base." | [I] |
| Unknown / other org's document | 404 | `DOCUMENT_NOT_FOUND` | "Document not found." | [I] |
| Invalid assistant token | 401 | `ASSISTANT_TOKEN_INVALID` | "This assistant link is no longer valid." | [E] |
| Missing / invalid / expired JWT | 401 | `AUTH_TOKEN_INVALID` | "Please log in again." | [I] |
| Wrong email or password | 401 | `AUTH_INVALID_CREDENTIALS` | "Email or password is incorrect." | [I] |
| Email taken | 409 | `EMAIL_ALREADY_REGISTERED` | "An account with this email already exists." | [I] |
| Bad input (e.g. password < 8 chars) | 400 | `VALIDATION_FAILED` (+ field errors) | Field-specific | [I] |
| Empty question | 400 | `QUESTION_EMPTY` | "Please type a question." | [E] |
| Question too long (> 1,000 chars) | 400 | `QUESTION_TOO_LONG` | "Please keep questions under 1,000 characters." | [R] |
| No relevant knowledge | 200 | outcome `UNANSWERED` (not an error) | "I couldn't find this in the knowledge base." | [E] |
| LLM failure | 503 | `LLM_UNAVAILABLE` | "The assistant is temporarily unavailable. Please try again." | [E] |
| Decision-model failure | 200 `NEEDS_REVIEW`, or 503 if nothing useful can be said | `DECISION_MODEL_UNAVAILABLE` | "I can't evaluate this right now; here is the relevant policy." | [E] |
| Document processing failure | document `status=FAILED` + `errorCode` | `DOCUMENT_PROCESSING_FAILED`, `PDF_NO_TEXT` | "We couldn't read text from this PDF (it may be scanned)." | [E] |
| Rate limit | 429 | `RATE_LIMITED` | "Too many questions. Please wait a moment." | [R] |
| Invalid decision request (internal) | 422 | `DECISION_INVALID` | — | [R] |
| Missing / wrong internal key | 401 | `INTERNAL_KEY_INVALID` | — | [R] |
