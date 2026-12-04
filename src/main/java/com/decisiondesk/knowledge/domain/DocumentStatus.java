package com.decisiondesk.knowledge.domain;

/** Lifecycle of an uploaded PDF: stored, then processed in the background into searchable chunks. */
public enum DocumentStatus {
    PROCESSING,
    READY,
    FAILED
}
