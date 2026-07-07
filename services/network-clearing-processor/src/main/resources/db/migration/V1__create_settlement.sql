-- settlement: one row per Request-Id (mirrors authorizer_db's idempotency key), written by
-- ClearingService after either a successful mock clearing call (CLEARED) or exhausted retries
-- (FAILED - PLAN.md D11's dead-letter-via-status-column, not a separate DLQ topic). The unique
-- index doubles as the redelivery guard: a message reprocessed after a crash between the DB write
-- and the Kafka offset commit (SPEC.md) finds its row already here and is skipped, not duplicated.
CREATE TABLE settlement (
    id             BIGSERIAL PRIMARY KEY,
    request_id     VARCHAR(36)    NOT NULL,
    correlation_id VARCHAR(36)    NOT NULL,
    region         VARCHAR(16)    NOT NULL,
    amount         NUMERIC(19,2)  NOT NULL,
    status         VARCHAR(16)    NOT NULL,
    reason         VARCHAR(255),
    authorized_at  TIMESTAMPTZ    NOT NULL,
    settled_at     TIMESTAMPTZ    NOT NULL,
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX idx_settlement_request_id ON settlement (request_id);
