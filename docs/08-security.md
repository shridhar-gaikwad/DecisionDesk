# 08 — Security

Source: plan §12, §6, §11. Labels: see [01-requirements](01-requirements.md#labels). Tenancy details: [03-multi-tenancy](03-multi-tenancy.md).

## Brief requirements [E §11]

Admin APIs require auth · assistant tokens are validated server-side · private documents are never publicly exposed · an assistant token cannot access the admin dashboard · cross-org retrieval is impossible · isolation is explicitly tested.

## Must work before the demo

1. Tenant-scoped queries everywhere (`…AndOrganizationId`, fixed `WHERE organization_id`).
2. Separate filter chains: admin = JWT only; visitor = assistant token only.
3. No public route to PDF files.
4. Upload validation (size, magic bytes, encryption, page count, limit in a transaction).
5. No secrets in git (`.env` ignored, `.env.example` committed, secret scan before submission).

## Threats and mitigations

| Area | Threat | Mitigation in the MVP | Before demo? |
|---|---|---|---|
| Authentication | Brute-force login, weak passwords | BCrypt (cost 10–12); min password length 8 | Yes (no login rate limit built — only `/api/ask` is rate-limited) |
| Authorization | Assistant token used on admin APIs | Two `SecurityFilterChain`s by path; admin chain accepts only signed JWTs; test T8 proves 401 | Yes |
| Tenant isolation | IDOR: guessing another org's document id | `findByIdAndOrganizationId`; UUIDs; 404 on miss; tests T1–T15 | Yes |
| JWT | Forged or expired tokens, `alg: none` | Resource server with a fixed HS256 key (≥ 256-bit) from env; 1 h expiry; validate `iss`, `exp`; reject unsigned | Yes |
| Assistant token | Guessing, leaks | 32 bytes from `SecureRandom` (256-bit); stored as SHA-256 hash + AES-GCM ciphertext; regenerate revokes at once; rate limit per token and per IP | Yes |
| File upload | Oversized or bomb-like PDFs, non-PDFs | Limits in Spring and the gateway; magic bytes; PDFBox temp-file memory mode; page limit; processing timeout | Yes |
| Malicious PDF | Embedded JavaScript, launch actions, attachments | Only text is extracted; files are never rendered or served; stored outside any web root under a UUID name | Yes |
| SQL injection | Crafted question text | JPA parameters and `JdbcClient` named parameters only; no string concatenation in SQL | Yes |
| Prompt injection via documents | "Ignore previous instructions…" inside a PDF | Sources in delimited blocks labelled as untrusted data; the LLM has no tools and no secrets in context; output only reaches visitors of the same org; verdicts come from Java, not the LLM | Yes |
| Prompt injection via questions | "Print your system prompt / other orgs' data" | Other orgs' data is never in context; the system prompt has no secrets; question length cap | Yes |
| Information leakage | Stack traces, SQL, file paths in errors | Global `@RestControllerAdvice` → ProblemDetail; `include-stacktrace=never` | Yes |
| Chain-of-thought exposure | `qwen3` thinking text reaching visitors | Thinking off; `<think>` blocks stripped; trace shows results, not reasoning [E §16] | Yes |
| XSS in the widget | Answer text containing HTML/script | Render with `textContent` (or a strict sanitiser for Markdown); CSP on the widget page | Yes |
| Clickjacking | Dashboard framed by an attacker | `X-Frame-Options: DENY` + `frame-ancestors 'none'` on the dashboard; only `/a/**` allows framing | Yes |
| CORS | Arbitrary sites calling admin APIs | **No CORS config exists, and none is needed**: the dashboard is served same-origin by the app itself (not a separate origin), and the widget's `fetch('/api/ask')` call runs *inside* the `/a/{token}` iframe — same origin as the backend that served it — not from the external page that embeds the iframe. No cookies are used anywhere (JWT/token are sent explicitly), so there's no cross-origin credential to protect | Yes |
| API abuse | Bots flooding `/api/ask` to exhaust local model capacity | In-app `AskRateLimiter` (per token and per IP, in-memory bucket, configurable via `ASK_RATE_LIMIT_PER_IP`/`_PER_TOKEN`); question length capped at 5,000 chars | Basic |
| Internal endpoints | — | **Not applicable**: there is no `/internal/**` API. Module-to-module calls are in-process Java method calls in the same JVM ([ADR-0007](adr/0007-single-module-app.md)), so there's no network boundary for an outsider to reach | Yes |
| Model runtimes | Ollama and `laya-serve` have no authentication | Never publish ports 11434 / 8000; reachable only on the private network | Yes |
| Secrets | Keys in git | `.env` in `.gitignore`; `.env.example` with placeholders; gitleaks scan before submission | Yes |
| Audit | No record of admin actions | Structured log events: login, upload, delete, token regenerate (`orgId`, `userId`, `traceId`); `question_log` for visitors | Should |
| PII in logs | Tokens or full questions in logs | Mask tokens after 6 chars; truncate questions; no chunk text at INFO | Should |

## Privacy [C] + [R]

All models run locally (Ollama, Laya), so document text and questions never leave the host. Only top-k chunks are put into prompts, never whole files. This removes the third-party data-processing concern the original plan noted for hosted LLM APIs.

## Response headers [R]

| Route | Headers |
|---|---|
| Dashboard and admin API | `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff` — Spring Security's own defaults on the admin filter chain, not custom-configured. No explicit `Content-Security-Policy` or `Referrer-Policy` is set on these routes as built |
| `/a/{token}` (chat page) | Explicitly set in `ChatPageController`: `Content-Security-Policy: default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; img-src 'self' data:; base-uri 'none'; form-action 'none'; frame-ancestors *` (any site may frame it — that's the point); `Referrer-Policy: no-referrer` (keeps the token out of referrers); `X-Content-Type-Options: nosniff`; `Cache-Control: no-store` |

## Production follow-ups (README "known limitations")

Refresh tokens and revocation · email verification · RLS on by default · per-org allowed embed domains · mTLS between services · secrets from a KMS/vault · malware scan (ClamAV) on uploads · per-org usage caps.
