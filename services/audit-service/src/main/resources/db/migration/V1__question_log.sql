-- One row per visitor question, for usage statistics. Question text is truncated; no visitor identity.
-- organization_id/assistant_id are plain UUIDs, not foreign keys: this service owns no identity or
-- assistant tables and no cross-service FKs exist (see documents-service's V1__init.sql / V3__assistant.sql).
-- Tradeoff of dropping the FKs' ON DELETE CASCADE: deleting an organization or assistant in
-- Documents Service no longer cascades here, so its question_log rows would outlive it until a
-- cross-service cleanup call is added (the same kind of gap already documented for Ingestion &
-- RAG Service's orphaned chunks).
CREATE TABLE IF NOT EXISTS question_log (
    id               uuid        PRIMARY KEY,
    organization_id  uuid        NOT NULL,
    assistant_id     uuid        NOT NULL,
    session_id       varchar(64),
    question_text    text        NOT NULL,
    outcome          text        NOT NULL,
    citations        jsonb       NOT NULL DEFAULT '[]'::jsonb,
    best_similarity  double precision,
    latency_ms       int         NOT NULL,
    created_at       timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT question_log_outcome_check CHECK (outcome IN ('ANSWERED', 'UNANSWERED', 'NEEDS_REVIEW', 'ERROR'))
);

CREATE INDEX IF NOT EXISTS question_log_org_created_idx ON question_log (organization_id, created_at DESC);
