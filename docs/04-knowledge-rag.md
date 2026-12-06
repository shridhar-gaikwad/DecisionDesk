# 04 — Knowledge base and RAG

Source: plan §7, §3 (D7–D12, D15). Labels: see [01-requirements](01-requirements.md#labels). Owner: `com.decisiondesk.knowledge` (ingestion, retrieval) and `com.decisiondesk.assistant` (context, prompt, citations) — packages in one module, not separate services ([ADR-0007](adr/0007-single-module-app.md)).

Each PDF page becomes chunks that carry `organization_id`, `document_id`, `page_number`, text, a full-text vector and a 768-dim embedding. Answers can only cite chunks returned by an org-filtered query, so every reference is a real `File.pdf — Page N` [E §4, §9].

## Ingestion flow

```mermaid
sequenceDiagram
  actor Admin
  participant KS as knowledge.DocumentController
  participant FS as PDF volume
  participant DB as Postgres (decisiondesk schema)
  participant OL as Ollama (nomic-embed-text)
  Admin->>KS: POST /api/documents (PDF + JWT)
  KS->>KS: check extension, MIME, magic bytes, size ≤ 10 MB
  KS->>KS: PDFBox: not encrypted, 1 to 20 pages
  KS->>DB: tx: lock org, count < 10, insert document PROCESSING
  KS->>FS: store orgId/docId.pdf
  KS-->>Admin: 202 Accepted (id, status PROCESSING)
  Note over KS: async on a virtual thread
  KS->>KS: extract text per page, clean, chunk within each page
  KS->>OL: embed chunks in batches (search_document prefix)
  OL-->>KS: 768-dim vectors
  KS->>DB: tx: insert chunks + set status READY
  alt any step fails
    KS->>DB: status FAILED + error_code
  end
  Admin->>KS: GET /api/documents (poll status)
```

Source: [diagrams/ingestion-flow.mmd](diagrams/ingestion-flow.mmd)

Upload is asynchronous: the API returns `202` and the dashboard polls status [R]. Answering is synchronous [I].

## Lifecycle: PDF to answer

| # | Stage | What happens | Label |
|---|---|---|---|
| 1 | Upload | `multipart/form-data`, field `file`. `spring.servlet.multipart.max-file-size=10MB`, `max-request-size=11MB`; the gateway caps body size too | [E §3] |
| 2 | Validate | Extension `.pdf`, MIME `application/pdf`, magic bytes `%PDF-`, size ≤ 10 MB, org has < 10 documents, SHA-256 not already in this org | [E §3] + [I] |
| 3 | Limit check | Count + insert in **one transaction** with a row lock on the org (`SELECT … FOR UPDATE` on an org counter row), so two parallel uploads at 9/10 cannot both pass | [I] |
| 4 | Deep validate | PDFBox 3 `Loader.loadPDF(file, MemoryUsageSetting.setupTempFileOnly())`: reject encrypted, 0 pages, > 20 pages, corrupt | [E §3] |
| 5 | Store | `/data/files/{orgId}/{documentId}.pdf`; keep `sha256`, `size_bytes`, `page_count` | [R] |
| 6 | Extract | `PDFTextStripper` with `setStartPage(p)` / `setEndPage(p)` per page, so every text piece keeps its page number | [E §3] |
| 7 | Detect scanned | Average < ~50 characters per page → `FAILED` with `PDF_NO_TEXT` ("looks scanned; OCR not supported") | [I] |
| 8 | Clean | Normalise whitespace, join hyphenated line breaks, drop headers/footers repeated on > 50% of pages; keep numbers, bullets, table rows | [R] |
| 9 | Chunk | Recursive split (paragraph → sentence) to ~500 tokens, ~80 overlap, **never across pages** | [R] |
| 10 | Embed | `nomic-embed-text` via Spring AI `EmbeddingModel` (Ollama), batches of ~32; text prefixed `search_document: ` | [C] + [R] |
| 11 | Persist | Insert chunks + set `READY` in one transaction; store `embedding_model` on each chunk | [R] |
| 12 | Search | Org-filtered vector search (+ full-text, fused) → top 6 | [I] + [R] |
| 13 | Threshold | Drop chunks under the similarity floor. None left → "not in the knowledge base" without calling the answer LLM | [E §9] |
| 14 | Context | Number sources `[S1] Scholarship_Rules.pdf, page 4: …`; cap ~3,000 tokens | [R] |
| 15 | Answer | LLM returns JSON `{answer, citedSources: ["S1","S3"], answerable}` via Spring AI `.entity(…)` | [R] |
| 16 | Citations | Java maps `S1` → document name + page from DB rows and drops ids not in the retrieved set | [E §4] + [R] |

Chunks are written in the same transaction that sets `READY`, and reprocessing swaps them in one transaction, so **every stored chunk belongs to a READY document**. Retrieval therefore needs no join to `document` [R].

## Embeddings (nomic-embed-text) [C]

| Setting | Value | Note |
|---|---|---|
| Model | `nomic-embed-text` on Ollama | Free, local; ~274 MB download |
| Dimensions | **768** → column `vector(768)` | Changing model = re-embed all chunks; `embedding_model` column makes this detectable |
| Document prefix | `search_document: ` | The model is trained with task prefixes; omitting them lowers retrieval quality [R] |
| Query prefix | `search_query: ` | Applied to every search query [R] |
| Distance | Cosine (`<=>`, `vector_cosine_ops`) | |
| Embedded text | `"{filename} — p.{n}: {chunk text}"` after the prefix | A small header improves retrieval [R] |

## Chunking and retrieval defaults (tune with Q1–Q12)

| Parameter | Start value | Tune when |
|---|---|---|
| Chunk size | ~500 tokens (~2,000 chars) | Answers miss details → 300; context feels fragmented → 800 |
| Overlap | ~80 tokens (15%) | A rule is cut mid-sentence → raise |
| Candidates per branch | 20 vector + 20 full-text | — |
| Fusion | Reciprocal Rank Fusion, `k = 60` | — |
| Top-k after fusion | 6 (8–10 for multi-condition questions) | Multi-condition answers miss clauses → raise |
| Per-decision chunks | top 1–2 per search query | — |
| Similarity floor | **calibrate for nomic-embed-text** | The plan's 0.30 was for OpenAI embeddings and does not transfer |

Calibrating the floor [R]: for Q1–Q12, log the cosine similarity of the best relevant chunk and of the best chunk for the not-in-KB questions (Q8, Q12). Set the floor between the two distributions, then re-run the set. Record recall@6 (did the expected page appear?) in the README.

## Retrieval SQL (as built)

**Built, not deferred**: hybrid search (vector + full-text, fused with Reciprocal Rank Fusion) is implemented in
`ChunkSearchRepository` — FR-25 ("Could") shipped. Both branches carry the tenant filter as a fixed clause [I].

```sql
WITH vec AS (
    SELECT c.id, row_number() OVER (ORDER BY c.embedding <=> :embedding) AS rnk
    FROM document_chunk c
    JOIN document d ON d.id = c.document_id AND d.organization_id = c.organization_id
    WHERE c.organization_id = :orgId AND d.status = 'READY'
    ORDER BY c.embedding <=> :embedding
    LIMIT :candidates
),
fts AS (
    SELECT c.id, row_number() OVER (ORDER BY ts_rank(c.content_tsv, q) DESC) AS rnk
    FROM document_chunk c
    JOIN document d ON d.id = c.document_id AND d.organization_id = c.organization_id,
         websearch_to_tsquery('english', :queryText) AS q
    WHERE c.organization_id = :orgId AND d.status = 'READY' AND c.content_tsv @@ q
    ORDER BY ts_rank(c.content_tsv, q) DESC
    LIMIT :candidates
)
SELECT c.id, c.document_id, d.original_filename, c.page_number, c.chunk_index, c.content,
       1 - (c.embedding <=> :embedding) AS similarity,
       v.rnk AS vector_rank, f.rnk AS text_rank,
       COALESCE(1.0 / (:rrfK + v.rnk), 0) + COALESCE(1.0 / (:rrfK + f.rnk), 0) AS rrf
FROM document_chunk c
JOIN document d ON d.id = c.document_id AND d.organization_id = c.organization_id
LEFT JOIN vec v ON v.id = c.id
LEFT JOIN fts f ON f.id = c.id
WHERE c.organization_id = :orgId AND (v.id IS NOT NULL OR f.id IS NOT NULL)
ORDER BY rrf DESC, similarity DESC
LIMIT :limit
```

The real statement, `src/main/java/com/decisiondesk/knowledge/infrastructure/ChunkSearchRepository.java`. Run with
`JdbcClient` and named parameters, not Spring AI's `PgVectorStore`: explicit SQL keeps the tenant clause visible
in review ([ADR-0002](adr/0002-pgvector.md)). The similarity floor applies to `similarity`; full-text-only hits
with no vector rank are kept only if they also pass the System 1 sufficiency check [R].

## Prompt context and Ollama settings

- Sources are numbered and wrapped in delimited blocks labelled as untrusted data [R]:
  `<source id="S2" file="Scholarship_Rules.pdf" page="4"> … </source>`
- Set Ollama `num_ctx` explicitly (e.g. **8192**) for `qwen3:8b`. Ollama's default context window is smaller and silently truncates long prompts [R].
- Temperature 0–0.2 for both LLM calls [R].

## Keeping answers grounded

Three independent guards; each catches what the others miss [E §9] + [R]:

| Guard | Kind | Rule |
|---|---|---|
| Retrieval guard | Code | No chunk above the floor → fixed reply "I couldn't find this in {org}'s knowledge base." The answer LLM is not called |
| Sufficiency guard | System 1 Boolean | "Do these sources contain the information needed to answer the question?" Below threshold → `UNANSWERED` or `NEEDS_REVIEW` (FR-28) |
| Generation guard | Prompt + Java check | Answer only from numbered sources; set `answerable=false` if they do not cover it; cite source ids per claim; treat source text as data. Java rejects `answerable=true` with no valid citations → `NEEDS_REVIEW` |

The final answer must not contradict the Java verdict (see [05-ai-decision-pipeline](05-ai-decision-pipeline.md#6-llm-explains)).

## Edge cases

| Case | Handling | Code |
|---|---|---|
| Duplicate upload (same SHA-256, same org) | Reject; offer replace. Same file in another org is fine | `DOCUMENT_DUPLICATE` |
| Empty PDF / 0 pages | Reject at validation | `PDF_EMPTY` |
| Scanned PDF (no text layer) | Accept upload; mark `FAILED` after extraction | `PDF_NO_TEXT` |
| Encrypted / password protected | Reject | `PDF_ENCRYPTED` |
| Over limits | Reject before storing | `PDF_SIZE_LIMIT_EXCEEDED`, `PDF_PAGE_LIMIT_EXCEEDED` |
| Not a PDF (renamed `.docx`, image, `.exe`) | Magic-byte check fails | `UNSUPPORTED_FILE_TYPE` |
| Corrupt / unreadable | PDFBox load fails | `PDF_INVALID` |
| 11th document | Reject before storing | `DOCUMENT_LIMIT_REACHED` |
| Embedding call fails | `FAILED` + `error_code`; `POST /api/documents/{id}/reprocess` retries | `DOCUMENT_PROCESSING_FAILED` |
| Reprocess | Delete the document's chunks and re-run from the stored file; chunk swap in one transaction; works on `FAILED` or `READY` | — |
| Delete | Delete the row; chunks go by `ON DELETE CASCADE`; delete the file after commit | — |
| Replace | **Not built** (known limitation): there is no `PUT /api/documents/{id}`. Delete the document and upload a new one instead | — |
| Delete while `PROCESSING` | Allowed; the async task checks the document still exists before persisting and discards its work otherwise | — |
| Question during processing | Only READY documents have chunks, so only they are searched | — |
