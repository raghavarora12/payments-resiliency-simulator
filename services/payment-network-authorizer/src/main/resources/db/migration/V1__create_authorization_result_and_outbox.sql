-- authorization_result: one row per Request-Id (PLAN.md D8) - the idempotent check-before-process
-- flow looks this up before ever calling the mock auth network again.
CREATE TABLE authorization_result (
    id            BIGSERIAL PRIMARY KEY,
    request_id    VARCHAR(36)  NOT NULL,
    result        VARCHAR(16)  NOT NULL,
    reason        VARCHAR(255),
    region        VARCHAR(16)  NOT NULL,
    authorized_at TIMESTAMPTZ  NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX idx_authorization_result_request_id ON authorization_result (request_id);

-- outbox: written in the same transaction as authorization_result for an APPROVED result only
-- (PaymentDeclined is terminal, no outbox row - Phase 5c) so the DB write and the eventual Kafka
-- publish never require a dual-write. Phase 5c's OutboxPublisher polls the unpublished rows.
CREATE TABLE outbox (
    id             BIGSERIAL PRIMARY KEY,
    event_type     VARCHAR(64) NOT NULL,
    payload        TEXT        NOT NULL,
    region         VARCHAR(16) NOT NULL,
    correlation_id VARCHAR(36) NOT NULL,
    published      BOOLEAN     NOT NULL DEFAULT FALSE,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Partial index so Phase 5c's poller (WHERE published = false) doesn't scan published history.
CREATE INDEX idx_outbox_unpublished ON outbox (created_at) WHERE published = FALSE;
