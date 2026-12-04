-- One row per visitor question, for usage statistics (FR-21). Question text is truncated; no visitor identity.

CREATE TABLE question_log (
    id               uuid        PRIMARY KEY,
    organization_id  uuid        NOT NULL REFERENCES organization (id) ON DELETE CASCADE,
    assistant_id     uuid        NOT NULL REFERENCES assistant (id) ON DELETE CASCADE,
    session_id       varchar(64),
    question_text    text        NOT NULL,
    question_type    text,
    outcome          text        NOT NULL,
    citations        jsonb       NOT NULL DEFAULT '[]'::jsonb,
    best_similarity  double precision,
    latency_ms       int         NOT NULL,
    created_at       timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT question_log_outcome_check CHECK (outcome IN ('ANSWERED', 'UNANSWERED', 'NEEDS_REVIEW', 'ERROR'))
);

CREATE INDEX question_log_org_created_idx ON question_log (organization_id, created_at DESC);
