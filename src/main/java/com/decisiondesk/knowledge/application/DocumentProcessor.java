package com.decisiondesk.knowledge.application;

import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import jakarta.annotation.PreDestroy;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.decisiondesk.config.DecisionDeskProperties;
import com.decisiondesk.knowledge.domain.DocumentStatus;
import com.decisiondesk.knowledge.infrastructure.ChunkRepository;
import com.decisiondesk.knowledge.infrastructure.ChunkRepository.NewChunk;
import com.decisiondesk.knowledge.infrastructure.Document;
import com.decisiondesk.knowledge.infrastructure.DocumentRepository;
import com.decisiondesk.knowledge.infrastructure.FileStorage;

/**
 * Background pipeline that turns a stored PDF into the knowledge base (docs/04-knowledge-rag.md):
 * per-page text -> clean -> chunks (never across pages) -> embeddings (nomic-embed-text, search_document prefix)
 * -> document_chunk rows with page numbers, vectors and full-text, all tagged with the organization.
 * Chunks and the READY status are written in one transaction, so a document is searchable only when complete.
 */
@Component
public class DocumentProcessor {

    static final String PDF_NO_TEXT = "PDF_NO_TEXT";
    static final String PROCESSING_FAILED = "DOCUMENT_PROCESSING_FAILED";
    private static final int MIN_TEXT_CHARS = 20;
    private static final int HEADER_FOOTER_MAX_CHARS = 2000;
    private static final Logger log = LoggerFactory.getLogger(DocumentProcessor.class);

    private final DocumentRepository documents;
    private final ChunkRepository chunks;
    private final FileStorage storage;
    private final TextChunker chunker;
    private final EmbeddingModel embeddingModel;
    private final TransactionTemplate transaction;
    private final DecisionDeskProperties properties;
    private final String embeddingModelName;
    /** Bounded: at most processing-concurrency documents at once, the rest queue (CPU-only Ollama is slow). */
    private final ExecutorService executor;

    public DocumentProcessor(DocumentRepository documents, ChunkRepository chunks, FileStorage storage,
            TextChunker chunker, EmbeddingModel embeddingModel, PlatformTransactionManager transactionManager,
            DecisionDeskProperties properties, @Value("${spring.ai.ollama.embedding.model}") String embeddingModelName) {
        this.documents = documents;
        this.chunks = chunks;
        this.storage = storage;
        this.chunker = chunker;
        this.embeddingModel = embeddingModel;
        this.transaction = new TransactionTemplate(transactionManager);
        this.properties = properties;
        this.embeddingModelName = embeddingModelName;
        this.executor = Executors.newFixedThreadPool(properties.knowledge().processingConcurrency(),
                Thread.ofVirtual().name("document-processing-", 1).factory());
    }

    /** Queue a document for processing; call only after its row is committed. */
    public void submit(UUID organizationId, UUID documentId) {
        executor.submit(() -> process(organizationId, documentId));
    }

    void process(UUID organizationId, UUID documentId) {
        Document document = documents.findByIdAndOrganizationId(documentId, organizationId).orElse(null);
        if (document == null || document.getStatus() != DocumentStatus.PROCESSING) {
            return; // deleted or already handled meanwhile
        }
        long started = System.nanoTime();
        try {
            Extracted extracted = extractPages(storage.read(document.getStoragePath()));
            List<PageText> pages = extracted.pages();
            int textChars = pages.stream().mapToInt(page -> page.text().length()).sum();
            if (textChars < MIN_TEXT_CHARS) {
                fail(organizationId, documentId, PDF_NO_TEXT); // scanned or image-only PDF
                return;
            }
            List<PendingChunk> pending = chunkPages(pages);
            addHeaderFooterChunk(pending, extracted.headerFooterLines());
            List<NewChunk> embedded = embed(document.getOriginalFilename(), pending);
            int count = embedded.size();
            transaction.executeWithoutResult(status -> {
                Document current = documents.findByIdAndOrganizationId(documentId, organizationId).orElse(null);
                if (current == null) {
                    return; // deleted while processing
                }
                chunks.deleteByDocument(organizationId, documentId);
                chunks.insertAll(organizationId, documentId, embeddingModelName, embedded);
                current.markReady(count);
            });
            log.info("Document ready: orgId={}, documentId={}, pages={}, chunks={}, ms={}", organizationId, documentId,
                    pages.size(), count, (System.nanoTime() - started) / 1_000_000);
        } catch (RuntimeException | IOException ex) {
            log.warn("Document processing failed: orgId={}, documentId={}", organizationId, documentId, ex);
            fail(organizationId, documentId, PROCESSING_FAILED);
        }
    }

    /**
     * Text per page in the PDF's own reading order. sortByPosition stays off: sorting by position reads straight
     * across the page and merges lines of side-by-side columns, while the content order keeps each column whole.
     * Running headers/footers and page numbers are removed before cleaning and chunking.
     */
    private Extracted extractPages(byte[] pdfBytes) throws IOException {
        List<String> raw = new ArrayList<>();
        try (PDDocument pdf = Loader.loadPDF(pdfBytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(false);
            stripper.setLineSeparator("\n");
            for (int page = 1; page <= pdf.getNumberOfPages(); page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                raw.add(normalizeUnicode(stripper.getText(pdf)));
            }
        }
        HeaderFooterRemover.Result removed = HeaderFooterRemover.remove(raw);
        List<String> withoutHeaders = removed.pages();
        List<PageText> pages = new ArrayList<>(withoutHeaders.size());
        for (int i = 0; i < withoutHeaders.size(); i++) {
            pages.add(new PageText(i + 1, clean(withoutHeaders.get(i))));
        }
        return new Extracted(pages, removed.headerFooterLines());
    }

    /**
     * Header/footer text can matter (policy name, version, effective date, department). It is removed from every
     * page to avoid repetition, then kept once as its own searchable chunk, cited at the first page it appeared on.
     */
    private static void addHeaderFooterChunk(List<PendingChunk> pending, List<HeaderFooterRemover.KeptLine> lines) {
        if (lines.isEmpty()) {
            return;
        }
        StringBuilder text = new StringBuilder("Header and footer text repeated on the pages of this document: ");
        for (int i = 0; i < lines.size(); i++) {
            text.append(i == 0 ? "" : " | ").append(lines.get(i).text());
        }
        String content = text.length() > HEADER_FOOTER_MAX_CHARS
                ? text.substring(0, HEADER_FOOTER_MAX_CHARS)
                : text.toString();
        pending.add(new PendingChunk(lines.getFirst().firstPage(), pending.size(), content));
    }

    /**
     * NFKC folds ligatures (ﬁ → fi), full-width and compatibility characters and non-breaking spaces, so search
     * matches what people type. Typographic quotes and dashes become plain ones; bullets become "- ";
     * soft hyphens and zero-width characters are removed.
     */
    static String normalizeUnicode(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC)
                .replaceAll("[\\u00AD\\u200B-\\u200D\\u2060\\uFEFF]", "")
                .replaceAll("[\\u2018\\u2019\\u201A\\u201B\\u2032]", "'")
                .replaceAll("[\\u201C\\u201D\\u201E\\u201F\\u2033]", "\"")
                .replaceAll("[\\u2010\\u2011\\u2012\\u2013\\u2014\\u2015\\u2212]", "-")
                .replaceAll("(?m)^\\s*[\\u2022\\u2023\\u2043\\u2219\\u25AA\\u25AB\\u25CF\\u25E6\\u25A0\\u25A1\\u2027\\uF0B7\\uF0A7]\\s*", "- ")
                .replace(' ', ' ');
    }

    /** Joins words hyphenated across lines, drops control characters, keeps paragraph breaks. */
    static String clean(String raw) {
        return raw.replace("\r", "")
                .replaceAll("(\\p{L})-\\n(\\p{Ll})", "$1$2")
                .replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "")
                .replaceAll("[ \\t]+", " ")
                .replaceAll("\\n{3,}", "\n\n")
                .strip();
    }

    /**
     * Page by page, section by section: a chunk never spans two pages or two sections. A chunk that does not start
     * with its section heading gets "Section: …" in front, so mid-section text still says what it is about.
     */
    private List<PendingChunk> chunkPages(List<PageText> pages) {
        List<PendingChunk> result = new ArrayList<>();
        int index = 0;
        String heading = null;
        for (PageText page : pages) {
            for (SectionSplitter.Section section : SectionSplitter.split(page.text(), heading)) {
                heading = section.heading();
                for (String content : chunker.chunk(section.text())) {
                    result.add(new PendingChunk(page.number(), index++, withHeading(section.heading(), content)));
                }
            }
        }
        return result;
    }

    private static String withHeading(String heading, String content) {
        if (heading == null || content.startsWith(heading)) {
            return content;
        }
        return "Section: " + heading + "\n" + content;
    }

    /**
     * What gets embedded (docs/04-knowledge-rag.md): "search_document: {filename} — p.{n}: {chunk}". The small header
     * ties a passage to its document; the stored chunk text stays without it.
     */
    private List<NewChunk> embed(String filename, List<PendingChunk> pending) {
        String prefix = properties.embedding().documentPrefix();
        int expectedDims = properties.embedding().dimensions();
        int batchSize = properties.knowledge().embeddingBatchSize();
        List<NewChunk> result = new ArrayList<>(pending.size());
        for (int from = 0; from < pending.size(); from += batchSize) {
            List<PendingChunk> batch = pending.subList(from, Math.min(pending.size(), from + batchSize));
            List<float[]> vectors = embeddingModel.embed(batch.stream()
                    .map(chunk -> prefix + filename + " — p." + chunk.page() + ": " + chunk.content())
                    .toList());
            for (int i = 0; i < batch.size(); i++) {
                float[] vector = vectors.get(i);
                if (vector.length != expectedDims) {
                    throw new IllegalStateException("Embedding has " + vector.length + " dimensions; expected " + expectedDims);
                }
                PendingChunk chunk = batch.get(i);
                result.add(new NewChunk(chunk.page(), chunk.index(), chunk.content(),
                        TextChunker.estimateTokens(chunk.content()), vector));
            }
        }
        return result;
    }

    private void fail(UUID organizationId, UUID documentId, String code) {
        transaction.executeWithoutResult(status -> documents.findByIdAndOrganizationId(documentId, organizationId)
                .ifPresent(document -> {
                    chunks.deleteByDocument(organizationId, documentId);
                    document.markFailed(code);
                }));
    }

    /** Documents still PROCESSING at startup were interrupted; mark them FAILED so the admin can reprocess. */
    @EventListener(ApplicationReadyEvent.class)
    void failInterruptedDocuments() {
        Integer count = transaction.execute(status ->
                documents.failAllWithStatus(DocumentStatus.PROCESSING, DocumentStatus.FAILED, PROCESSING_FAILED));
        if (count != null && count > 0) {
            log.warn("Marked {} interrupted document(s) FAILED; they can be reprocessed", count);
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
    }

    private record PageText(int number, String text) {
    }

    private record Extracted(List<PageText> pages, List<HeaderFooterRemover.KeptLine> headerFooterLines) {
    }

    private record PendingChunk(int page, int index, String content) {
    }
}
