package com.decisiondesk.assistant.application;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.decisiondesk.assistant.application.AnswerGenerator.GeneratedAnswer;
import com.decisiondesk.assistant.domain.AnswerOutcome;
import com.decisiondesk.assistant.infrastructure.Assistant;
import com.decisiondesk.assistant.infrastructure.QuestionLogRepository;
import com.decisiondesk.assistant.infrastructure.QuestionLogRepository.Citation;
import com.decisiondesk.common.security.TenantContext;
import com.decisiondesk.common.web.ApiException;
import com.decisiondesk.common.web.ErrorCode;
import com.decisiondesk.decision.DecisionPipeline;
import com.decisiondesk.decision.DecisionPipeline.PipelineAnswer;
import com.decisiondesk.decision.DecisionTrace;
import com.decisiondesk.knowledge.application.DocumentService;
import com.decisiondesk.knowledge.application.RetrievalService;
import com.decisiondesk.knowledge.application.RetrievalService.Retrieval;
import com.decisiondesk.knowledge.infrastructure.ChunkSearchRepository.ChunkHit;

/**
 * Visitor question → answer (FR-13). The tenant comes only from the assistant token.
 * Grounded RAG path: retrieve (tenant-filtered) → retrieval guard → LLM answer from numbered sources
 * → keep only citations of retrieved chunks. Decision questions ("am I eligible…?") first go through the
 * {@link DecisionPipeline} (LLM plan → System 1 → combiner → LLM explain); other questions, or an invalid plan, use RAG.
 */
@Service
public class AskService {

    public static final int MAX_QUESTION_LENGTH = 1000;
    private static final int FALLBACK_REFERENCES = 2;
    private static final Logger log = LoggerFactory.getLogger(AskService.class);
    private static final DecisionTrace RAG_TRACE =
            new DecisionTrace("rag", null, Map.of(), List.of(), null, null, List.of(), Map.of());

    private final AssistantService assistants;
    private final RetrievalService retrieval;
    private final AnswerGenerator generator;
    private final QuestionLogRepository questionLog;
    private final DecisionPipeline pipeline;
    private final DocumentService documents;

    public AskService(AssistantService assistants, RetrievalService retrieval, AnswerGenerator generator,
            QuestionLogRepository questionLog, DecisionPipeline pipeline, DocumentService documents) {
        this.pipeline = pipeline;
        this.assistants = assistants;
        this.retrieval = retrieval;
        this.generator = generator;
        this.questionLog = questionLog;
        this.documents = documents;
    }

    public AskResult ask(String token, String rawQuestion, String sessionId) {
        Assistant assistant = assistants.resolve(token);
        TenantContext tenant = assistants.tenantFor(assistant);
        String question = validate(rawQuestion);
        long started = System.nanoTime();

        if (!documents.hasReadyDocuments(tenant.orgId())) {
            // Nothing to plan or retrieve against: skip the plan call and the embedding call entirely.
            AskResult result =
                    new AskResult(notInKnowledgeBase(assistant), AnswerOutcome.UNANSWERED, List.of(), RAG_TRACE);
            record(tenant, sessionId, question, result.outcome(), List.of(), null, started);
            return withTrace(result, assistant.isDemoMode());
        }

        if (pipeline.enabled()) {
            Optional<PipelineAnswer> decided;
            try {
                decided = pipeline.answer(tenant.orgId(), question, notInKnowledgeBase(assistant));
            } catch (RuntimeException ex) {
                log.warn("Decision pipeline failed: orgId={}, assistantId={}", tenant.orgId(), assistant.getId(), ex);
                record(tenant, sessionId, question, AnswerOutcome.ERROR, List.of(), null, started);
                throw unavailable();
            }
            if (decided.isPresent()) {
                PipelineAnswer p = decided.get();
                record(tenant, sessionId, question, p.outcome(), p.references(), p.bestSimilarity(), started);
                return withTrace(new AskResult(p.answer(), p.outcome(), p.references(), p.trace()),
                        assistant.isDemoMode());
            }
        }

        Retrieval found;
        try {
            found = retrieval.retrieve(tenant.orgId(), question);
        } catch (RuntimeException ex) {
            log.warn("Retrieval failed: orgId={}, assistantId={}", tenant.orgId(), assistant.getId(), ex);
            record(tenant, sessionId, question, AnswerOutcome.ERROR, List.of(), null, started);
            throw unavailable();
        }

        if (found.isEmpty()) {
            AskResult result =
                    new AskResult(notInKnowledgeBase(assistant), AnswerOutcome.UNANSWERED, List.of(), RAG_TRACE);
            record(tenant, sessionId, question, result.outcome(), List.of(), found.bestSimilarity(), started);
            return withTrace(result, assistant.isDemoMode());
        }

        GeneratedAnswer generated;
        try {
            generated = generator.generate(question, found.chunks());
        } catch (RuntimeException ex) {
            log.warn("Answer generation failed: orgId={}, assistantId={}", tenant.orgId(), assistant.getId(), ex);
            record(tenant, sessionId, question, AnswerOutcome.ERROR, List.of(), found.bestSimilarity(), started);
            throw unavailable();
        }

        AskResult result = toResult(assistant, generated, found.chunks());
        record(tenant, sessionId, question, result.outcome(), result.references(), found.bestSimilarity(), started);
        return withTrace(result, assistant.isDemoMode());
    }

    /** FR-22/P3: the trace is only ever useful behind the assistant's demo mode, regardless of includeTrace. */
    private static AskResult withTrace(AskResult result, boolean demoMode) {
        if (demoMode || result.trace() == null) {
            return result;
        }
        return new AskResult(result.answer(), result.outcome(), result.references(), null);
    }

    private AskResult toResult(Assistant assistant, GeneratedAnswer generated, List<ChunkHit> chunks) {
        if (!generated.answerable()) {
            return new AskResult(notInKnowledgeBase(assistant), AnswerOutcome.UNANSWERED, List.of(), RAG_TRACE);
        }
        if (generated.citedSources().isEmpty() || generated.answer().isBlank()) {
            // Answer without valid citations cannot be trusted: point to the closest passages instead.
            List<Citation> closest = references(chunks.subList(0, Math.min(FALLBACK_REFERENCES, chunks.size())));
            return new AskResult("I found related information, but I couldn't confirm an exact answer. "
                    + "Please check the referenced pages or contact the organization.",
                    AnswerOutcome.NEEDS_REVIEW, closest, RAG_TRACE);
        }
        List<ChunkHit> cited = generated.citedSources().stream().map(chunks::get).toList();
        return new AskResult(generated.answer(), AnswerOutcome.ANSWERED, references(cited), RAG_TRACE);
    }

    /** File + page, de-duplicated, in citation order. */
    private static List<Citation> references(List<ChunkHit> chunks) {
        Set<Citation> unique = new LinkedHashSet<>();
        for (ChunkHit chunk : chunks) {
            unique.add(new Citation(chunk.filename(), chunk.pageNumber()));
        }
        return new ArrayList<>(unique);
    }

    private static String validate(String question) {
        String trimmed = question == null ? "" : question.strip();
        if (trimmed.isEmpty()) {
            throw new ApiException(ErrorCode.QUESTION_EMPTY, "Please type a question.");
        }
        if (trimmed.length() > MAX_QUESTION_LENGTH) {
            throw new ApiException(ErrorCode.QUESTION_TOO_LONG, "Please keep questions under 1,000 characters.");
        }
        return trimmed;
    }

    private static String notInKnowledgeBase(Assistant assistant) {
        return "I couldn't find this in the knowledge base. Please try rephrasing, or contact "
                + assistant.getDisplayName().replaceFirst("\\s*Assistant$", "") + " directly.";
    }

    private static ApiException unavailable() {
        return new ApiException(ErrorCode.LLM_UNAVAILABLE,
                "The assistant is temporarily unavailable. Please try again.");
    }

    /** Usage logging must never break the visitor's answer. */
    private void record(TenantContext tenant, String sessionId, String question, AnswerOutcome outcome,
            List<Citation> citations, Double bestSimilarity, long startedNanos) {
        long latencyMs = (System.nanoTime() - startedNanos) / 1_000_000;
        try {
            questionLog.insert(tenant.orgId(), tenant.principalId(), sessionId, question, outcome, citations,
                    bestSimilarity, latencyMs);
        } catch (RuntimeException ex) {
            log.warn("Could not record question: orgId={}", tenant.orgId(), ex);
        }
        log.info("Question answered: orgId={}, assistantId={}, outcome={}, references={}, ms={}", tenant.orgId(),
                tenant.principalId(), outcome, citations.size(), latencyMs);
    }

    /** trace: what the pipeline did; returned to the visitor only when asked for (FR-22). */
    public record AskResult(String answer, AnswerOutcome outcome, List<Citation> references, DecisionTrace trace) {
    }
}
