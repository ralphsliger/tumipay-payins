ALTER TABLE pay_in DROP CONSTRAINT pay_in_state_check;
ALTER TABLE pay_in ADD CONSTRAINT pay_in_state_check CHECK (
    state IN ('CREATED', 'AWAITING_PAYMENT', 'DETECTED', 'CONFIRMED', 'EXPIRED', 'ON_HOLD', 'FAILED')
);
ALTER TABLE pay_in
    ADD COLUMN hold_reasons VARCHAR(256) NOT NULL DEFAULT ''
        CHECK (hold_reasons ~ '^([A-Z_]{1,32}(,[A-Z_]{1,32})*)?$'),
    ADD COLUMN candidate_transaction_hash VARCHAR(66)
        CHECK (candidate_transaction_hash ~ '^0x[0-9a-f]{64}$'),
    ADD COLUMN candidate_log_index INTEGER CHECK (candidate_log_index >= 0),
    ADD CONSTRAINT pay_in_hold_reasons_state CHECK ((state = 'ON_HOLD') = (hold_reasons <> '')),
    ADD CONSTRAINT pay_in_candidate_complete CHECK (
        (candidate_transaction_hash IS NULL) = (candidate_log_index IS NULL)
    ),
    ADD CONSTRAINT pay_in_candidate_state CHECK (
        state NOT IN ('DETECTED', 'CONFIRMED') OR candidate_transaction_hash IS NOT NULL
    );

ALTER TABLE state_history DROP CONSTRAINT state_history_state_check;
ALTER TABLE state_history ADD CONSTRAINT state_history_state_check CHECK (
    state IN ('CREATED', 'AWAITING_PAYMENT', 'DETECTED', 'CONFIRMED', 'EXPIRED', 'ON_HOLD', 'FAILED')
);
ALTER TABLE state_history
    ADD COLUMN hold_reasons VARCHAR(256) NOT NULL DEFAULT ''
        CHECK (hold_reasons ~ '^([A-Z_]{1,32}(,[A-Z_]{1,32})*)?$'),
    ADD CONSTRAINT state_history_hold_reasons_state CHECK ((state = 'ON_HOLD') = (hold_reasons <> ''));

CREATE TABLE transfer_guard (
    network_code VARCHAR(32) NOT NULL REFERENCES network(code),
    transaction_hash VARCHAR(66) NOT NULL CHECK (transaction_hash ~ '^0x[0-9a-f]{64}$'),
    log_index INTEGER NOT NULL CHECK (log_index >= 0),
    deployment_id UUID REFERENCES asset_network(id),
    source_address VARCHAR(42) NOT NULL CHECK (source_address ~ '^0x[0-9a-f]{40}$'),
    destination_address VARCHAR(42) NOT NULL CHECK (destination_address ~ '^0x[0-9a-f]{40}$'),
    amount NUMERIC(78, 0) NOT NULL CHECK (
        amount > 0 AND amount <= 115792089237316195423570985008687907853269984665640564039457584007913129639935
    ),
    block_number BIGINT NOT NULL CHECK (block_number >= 0),
    occurred_at TIMESTAMPTZ NOT NULL,
    facts_sha256 BYTEA NOT NULL CHECK (octet_length(facts_sha256) = 32),
    reorganized BOOLEAN NOT NULL DEFAULT FALSE,
    conflicting BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (network_code, transaction_hash, log_index)
);

CREATE TABLE custody_event (
    id UUID PRIMARY KEY,
    provider_code VARCHAR(64) NOT NULL CHECK (provider_code ~ '^[A-Z][A-Z0-9_]{0,63}$'),
    event_id VARCHAR(128) NOT NULL CHECK (length(event_id) > 0),
    event_type VARCHAR(32) NOT NULL CHECK (
        event_type IN ('TRANSFER_DETECTED', 'CONFIRMATIONS_UPDATED', 'TRANSFER_REORGED')
    ),
    body BYTEA NOT NULL CHECK (octet_length(body) BETWEEN 1 AND 32768),
    body_sha256 BYTEA NOT NULL CHECK (octet_length(body_sha256) = 32),
    network_code VARCHAR(32) NOT NULL CHECK (network_code ~ '^[A-Z][A-Z0-9_]{0,31}$'),
    transaction_hash VARCHAR(66) NOT NULL CHECK (transaction_hash ~ '^0x[0-9a-f]{64}$'),
    log_index INTEGER NOT NULL CHECK (log_index >= 0),
    source_address VARCHAR(42) NOT NULL CHECK (source_address ~ '^0x[0-9a-f]{40}$'),
    destination_address VARCHAR(42) NOT NULL CHECK (destination_address ~ '^0x[0-9a-f]{40}$'),
    asset_code VARCHAR(32),
    token_contract VARCHAR(42) CHECK (token_contract ~ '^0x[0-9a-f]{40}$'),
    amount NUMERIC(78, 0) NOT NULL CHECK (
        amount > 0 AND amount <= 115792089237316195423570985008687907853269984665640564039457584007913129639935
    ),
    block_number BIGINT NOT NULL CHECK (block_number >= 0),
    confirmations INTEGER NOT NULL CHECK (confirmations >= 0),
    occurred_at TIMESTAMPTZ NOT NULL,
    event_at TIMESTAMPTZ NOT NULL CHECK (event_at >= occurred_at),
    routing_address VARCHAR(42) CHECK (routing_address ~ '^0x[0-9a-f]{40}$'),
    deployment_id UUID REFERENCES asset_network(id),
    received_at TIMESTAMPTZ NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING', 'PROCESSED', 'QUARANTINED', 'EXHAUSTED')),
    disposition VARCHAR(32) CHECK (
        disposition IN ('APPLIED', 'AWAITING_ADDRESS', 'UNKNOWN_ADDRESS', 'INVALID_DEPLOYMENT')
    ),
    attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at TIMESTAMPTZ NOT NULL,
    lease_token UUID,
    leased_until TIMESTAMPTZ,
    processed_at TIMESTAMPTZ,
    last_failure VARCHAR(64),
    CONSTRAINT custody_event_provider_unique UNIQUE (provider_code, event_id),
    CONSTRAINT custody_event_asset_reference CHECK (asset_code IS NOT NULL OR token_contract IS NOT NULL),
    CONSTRAINT custody_event_lease_complete CHECK ((lease_token IS NULL) = (leased_until IS NULL)),
    CONSTRAINT custody_event_finished CHECK ((status = 'PENDING') = (processed_at IS NULL))
);

CREATE INDEX custody_event_due_index ON custody_event(next_attempt_at, id) WHERE status = 'PENDING';
CREATE INDEX custody_event_routing_index ON custody_event(network_code, routing_address)
    WHERE status <> 'PROCESSED';
CREATE INDEX custody_event_identity_index ON custody_event(network_code, transaction_hash, log_index)
    WHERE status <> 'PROCESSED';

CREATE TABLE custody_event_conflict (
    id UUID PRIMARY KEY,
    original_event_id UUID NOT NULL REFERENCES custody_event(id),
    body BYTEA NOT NULL CHECK (octet_length(body) BETWEEN 1 AND 32768),
    body_sha256 BYTEA NOT NULL CHECK (octet_length(body_sha256) = 32),
    received_at TIMESTAMPTZ NOT NULL,
    UNIQUE (original_event_id, body_sha256)
);

CREATE TRIGGER immutable_event_conflict BEFORE UPDATE OR DELETE ON custody_event_conflict
    FOR EACH ROW EXECUTE FUNCTION reject_immutable_creation_change();

CREATE FUNCTION protect_custody_event() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Custody receipts are permanent' USING ERRCODE = '55000';
    END IF;
    IF ROW(OLD.id, OLD.provider_code, OLD.event_id, OLD.event_type, OLD.body, OLD.body_sha256,
           OLD.network_code, OLD.transaction_hash, OLD.log_index, OLD.source_address,
           OLD.destination_address, OLD.asset_code, OLD.token_contract, OLD.amount, OLD.block_number,
           OLD.confirmations, OLD.occurred_at, OLD.event_at, OLD.routing_address, OLD.deployment_id,
           OLD.received_at)
       IS DISTINCT FROM
       ROW(NEW.id, NEW.provider_code, NEW.event_id, NEW.event_type, NEW.body, NEW.body_sha256,
           NEW.network_code, NEW.transaction_hash, NEW.log_index, NEW.source_address,
           NEW.destination_address, NEW.asset_code, NEW.token_contract, NEW.amount, NEW.block_number,
           NEW.confirmations, NEW.occurred_at, NEW.event_at, NEW.routing_address, NEW.deployment_id,
           NEW.received_at) THEN
        RAISE EXCEPTION 'Custody receipt facts are immutable' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER protected_custody_event BEFORE UPDATE OR DELETE ON custody_event
    FOR EACH ROW EXECUTE FUNCTION protect_custody_event();

CREATE FUNCTION protect_transfer_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Transfer guards are permanent' USING ERRCODE = '55000';
    END IF;
    IF ROW(OLD.network_code, OLD.transaction_hash, OLD.log_index, OLD.deployment_id, OLD.source_address,
           OLD.destination_address, OLD.amount, OLD.block_number, OLD.occurred_at, OLD.facts_sha256,
           OLD.created_at)
       IS DISTINCT FROM
       ROW(NEW.network_code, NEW.transaction_hash, NEW.log_index, NEW.deployment_id, NEW.source_address,
           NEW.destination_address, NEW.amount, NEW.block_number, NEW.occurred_at, NEW.facts_sha256,
           NEW.created_at)
       OR (OLD.reorganized AND NOT NEW.reorganized)
       OR (OLD.conflicting AND NOT NEW.conflicting) THEN
        RAISE EXCEPTION 'Original transfer facts and safety flags are permanent' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER protected_transfer_guard BEFORE UPDATE OR DELETE ON transfer_guard
    FOR EACH ROW EXECUTE FUNCTION protect_transfer_guard();

CREATE FUNCTION protect_transfer_projection() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Transfer projections are permanent' USING ERRCODE = '55000';
    END IF;
    IF ROW(OLD.id, OLD.pay_in_id, OLD.deployment_id, OLD.network_code, OLD.transaction_hash,
           OLD.log_index, OLD.source_address, OLD.destination_address, OLD.amount, OLD.block_number,
           OLD.occurred_at, OLD.recorded_at)
       IS DISTINCT FROM
       ROW(NEW.id, NEW.pay_in_id, NEW.deployment_id, NEW.network_code, NEW.transaction_hash,
           NEW.log_index, NEW.source_address, NEW.destination_address, NEW.amount, NEW.block_number,
           NEW.occurred_at, NEW.recorded_at)
       OR NEW.confirmations < OLD.confirmations
       OR NEW.last_event_at < OLD.last_event_at
       OR (OLD.reorganized AND NOT NEW.reorganized)
       OR (OLD.conflicting AND NOT NEW.conflicting) THEN
        RAISE EXCEPTION 'Transfer facts are immutable and safety cannot regress' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER protected_transfer_projection BEFORE UPDATE OR DELETE ON transfer
    FOR EACH ROW EXECUTE FUNCTION protect_transfer_projection();

GRANT SELECT, INSERT, UPDATE ON custody_event, transfer_guard, transfer TO tumipay_runtime;
GRANT SELECT, INSERT ON custody_event_conflict TO tumipay_runtime;
