package com.decisiondesk.documents.document;

/** Lifecycle of an uploaded PDF: stored here, chunked/embedded by Ingestion & RAG Service. */
public enum DocumentStatus {
    PROCESSING,
    READY,
    FAILED
}
