ALTER TABLE asset_network ADD CONSTRAINT deployment_network_reference UNIQUE (id, network_code);

CREATE TABLE payer (
    id UUID PRIMARY KEY,
    document_type VARCHAR(32) NOT NULL CHECK (length(document_type) > 0),
    document_number VARCHAR(64) NOT NULL CHECK (length(document_number) > 0),
    full_name VARCHAR(200) NOT NULL CHECK (length(full_name) > 0),
    email VARCHAR(254) NOT NULL CHECK (length(email) >= 3),
    declared_wallet VARCHAR(42) CHECK (declared_wallet ~ '^0x[0-9a-f]{40}$')
);

CREATE TABLE pay_in (
    id UUID PRIMARY KEY,
    payer_id UUID NOT NULL UNIQUE REFERENCES payer(id),
    merchant_id UUID NOT NULL REFERENCES merchant(id),
    deployment_id UUID NOT NULL REFERENCES asset_network(id),
    network_code VARCHAR(32) NOT NULL,
    client_order_id VARCHAR(128) NOT NULL CHECK (length(client_order_id) > 0),
    expected_amount NUMERIC(78, 0) NOT NULL,
    maximum_amount NUMERIC(78, 0) NOT NULL,
    decimals INTEGER NOT NULL CHECK (decimals BETWEEN 0 AND 77),
    required_confirmations INTEGER NOT NULL CHECK (required_confirmations BETWEEN 1 AND 1000000),
    country_code VARCHAR(2) NOT NULL CHECK (country_code ~ '^[A-Z]{2}$'),
    description VARCHAR(512) NOT NULL,
    webhook_url VARCHAR(2048) NOT NULL,
    state VARCHAR(32) NOT NULL CHECK (state IN ('CREATED', 'AWAITING_PAYMENT', 'EXPIRED', 'FAILED')),
    history_sequence BIGINT NOT NULL CHECK (history_sequence > 0),
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    changed_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pay_in_client_order_unique UNIQUE (merchant_id, client_order_id),
    UNIQUE (id, merchant_id),
    UNIQUE (id, network_code),
    FOREIGN KEY (deployment_id, network_code) REFERENCES asset_network(id, network_code),
    CONSTRAINT pay_in_payer_scope CHECK (payer_id = id),
    CONSTRAINT pay_in_amount_range CHECK (
        expected_amount > 0 AND expected_amount <= maximum_amount AND
        maximum_amount <= 115792089237316195423570985008687907853269984665640564039457584007913129639935
    ),
    CONSTRAINT pay_in_lifetime CHECK (
        expires_at >= created_at + INTERVAL '1 minute' AND
        expires_at <= created_at + INTERVAL '1 day' AND changed_at >= created_at
    )
);

CREATE INDEX pay_in_deployment_index ON pay_in(deployment_id);
CREATE INDEX pay_in_expiration_index ON pay_in(expires_at, id)
    WHERE state IN ('CREATED', 'AWAITING_PAYMENT');

CREATE TABLE pay_in_metadata (
    pay_in_id UUID NOT NULL REFERENCES pay_in(id),
    name VARCHAR(64) NOT NULL CHECK (length(name) > 0),
    value VARCHAR(256) NOT NULL,
    PRIMARY KEY (pay_in_id, name)
);

CREATE TABLE address_guard (
    network_code VARCHAR(32) NOT NULL REFERENCES network(code),
    address VARCHAR(42) NOT NULL CHECK (address ~ '^0x[0-9a-f]{40}$'),
    pay_in_id UUID UNIQUE REFERENCES pay_in(id),
    PRIMARY KEY (network_code, address),
    UNIQUE (network_code, address, pay_in_id)
);

CREATE TABLE deposit_address (
    pay_in_id UUID PRIMARY KEY REFERENCES pay_in(id),
    network_code VARCHAR(32) NOT NULL,
    address VARCHAR(42) NOT NULL,
    provider_code VARCHAR(64) NOT NULL,
    UNIQUE (network_code, address),
    FOREIGN KEY (network_code, address, pay_in_id)
        REFERENCES address_guard(network_code, address, pay_in_id),
    FOREIGN KEY (pay_in_id, network_code) REFERENCES pay_in(id, network_code)
);

CREATE TABLE state_history (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    pay_in_id UUID NOT NULL REFERENCES pay_in(id),
    sequence BIGINT NOT NULL CHECK (sequence > 0),
    previous_state VARCHAR(32),
    state VARCHAR(32) NOT NULL CHECK (state IN ('CREATED', 'AWAITING_PAYMENT', 'EXPIRED', 'FAILED')),
    reason VARCHAR(64) NOT NULL,
    financial_effect VARCHAR(16) NOT NULL CHECK (financial_effect = 'NONE'),
    changed_at TIMESTAMPTZ NOT NULL,
    UNIQUE (pay_in_id, sequence),
    UNIQUE (id, pay_in_id, sequence)
);

CREATE TABLE outbox_notification (
    id UUID PRIMARY KEY,
    history_id UUID NOT NULL UNIQUE,
    pay_in_id UUID NOT NULL REFERENCES pay_in(id),
    sequence BIGINT NOT NULL CHECK (sequence > 0),
    destination VARCHAR(2048) NOT NULL,
    signing_key_reference VARCHAR(128) NOT NULL,
    payload BYTEA NOT NULL CHECK (octet_length(payload) BETWEEN 1 AND 32768),
    UNIQUE (pay_in_id, sequence),
    FOREIGN KEY (history_id, pay_in_id, sequence) REFERENCES state_history(id, pay_in_id, sequence)
);

CREATE TABLE api_idempotency (
    merchant_id UUID NOT NULL REFERENCES merchant(id),
    idempotency_key VARCHAR(128) NOT NULL CHECK (idempotency_key ~ '^[A-Za-z0-9._:-]{1,128}$'),
    pay_in_id UUID NOT NULL UNIQUE REFERENCES pay_in(id),
    fingerprint VARCHAR(64) NOT NULL CHECK (fingerprint ~ '^[0-9a-f]{64}$'),
    normalization_version INTEGER NOT NULL CHECK (normalization_version = 1),
    expiration_minutes INTEGER NOT NULL CHECK (expiration_minutes BETWEEN 1 AND 1440),
    status VARCHAR(32) NOT NULL CHECK (status IN ('PENDING', 'ALLOCATED', 'PERMANENT_FAILURE')),
    reply_status INTEGER,
    reply_body BYTEA,
    PRIMARY KEY (merchant_id, idempotency_key),
    FOREIGN KEY (pay_in_id, merchant_id) REFERENCES pay_in(id, merchant_id),
    CONSTRAINT creation_reply_consistent CHECK (
        (status = 'PENDING' AND reply_status IS NULL AND reply_body IS NULL) OR
        (status = 'ALLOCATED' AND reply_status IS NOT NULL AND reply_status = 201 AND reply_body IS NOT NULL) OR
        (status = 'PERMANENT_FAILURE' AND reply_status IS NOT NULL AND reply_status = 502 AND reply_body IS NOT NULL)
    ),
    CHECK (reply_body IS NULL OR octet_length(reply_body) BETWEEN 1 AND 32768)
);

CREATE TABLE address_request (
    pay_in_id UUID PRIMARY KEY REFERENCES pay_in(id),
    provider_request_id UUID NOT NULL UNIQUE CHECK (provider_request_id = pay_in_id),
    status VARCHAR(32) NOT NULL CHECK (
        status IN ('PENDING', 'CLAIMED', 'COMPLETED', 'PERMANENT_FAILURE', 'RETRY_EXHAUSTED')
    ),
    cycle_attempts INTEGER NOT NULL DEFAULT 0 CHECK (cycle_attempts BETWEEN 0 AND 8),
    total_attempts BIGINT NOT NULL DEFAULT 0 CHECK (total_attempts >= cycle_attempts),
    lease_token BIGINT NOT NULL DEFAULT 0 CHECK (lease_token >= 0),
    leased_until TIMESTAMPTZ,
    next_attempt_at TIMESTAMPTZ,
    last_failure VARCHAR(32) CHECK (last_failure IN ('TEMPORARY_FAILURE', 'LEASE_EXPIRED')),
    last_failed_at TIMESTAMPTZ,
    CHECK ((status = 'CLAIMED') = (leased_until IS NOT NULL)),
    CHECK ((status = 'PENDING') = (next_attempt_at IS NOT NULL))
);

CREATE INDEX address_request_due_index ON address_request(next_attempt_at, pay_in_id)
    WHERE status = 'PENDING';
CREATE INDEX address_request_lease_index ON address_request(leased_until, pay_in_id)
    WHERE status = 'CLAIMED';
CREATE INDEX address_request_exhausted_index ON address_request(last_failed_at, pay_in_id)
    WHERE status = 'RETRY_EXHAUSTED';

CREATE TABLE address_request_redrive (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    pay_in_id UUID NOT NULL REFERENCES address_request(pay_in_id),
    redriven_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    operator_name VARCHAR(128) NOT NULL DEFAULT session_user,
    operator_reference VARCHAR(64) NOT NULL,
    previous_token BIGINT NOT NULL,
    previous_cycle_attempts INTEGER NOT NULL,
    total_attempts BIGINT NOT NULL
);

CREATE INDEX address_request_redrive_order_index ON address_request_redrive(pay_in_id, redriven_at);

CREATE TABLE transfer (
    id UUID PRIMARY KEY,
    pay_in_id UUID NOT NULL REFERENCES pay_in(id),
    deployment_id UUID NOT NULL REFERENCES asset_network(id),
    network_code VARCHAR(32) NOT NULL REFERENCES network(code),
    transaction_hash VARCHAR(66) NOT NULL CHECK (transaction_hash ~ '^0x[0-9a-f]{64}$'),
    log_index INTEGER NOT NULL CHECK (log_index >= 0),
    source_address VARCHAR(42) NOT NULL CHECK (source_address ~ '^0x[0-9a-f]{40}$'),
    destination_address VARCHAR(42) NOT NULL CHECK (destination_address ~ '^0x[0-9a-f]{40}$'),
    amount NUMERIC(78, 0) NOT NULL CHECK (
        amount > 0 AND amount <= 115792089237316195423570985008687907853269984665640564039457584007913129639935
    ),
    block_number BIGINT NOT NULL CHECK (block_number >= 0),
    confirmations INTEGER NOT NULL CHECK (confirmations >= 0),
    occurred_at TIMESTAMPTZ NOT NULL,
    last_event_at TIMESTAMPTZ NOT NULL CHECK (last_event_at >= occurred_at),
    recorded_at TIMESTAMPTZ NOT NULL,
    reorganized BOOLEAN NOT NULL DEFAULT FALSE,
    conflicting BOOLEAN NOT NULL DEFAULT FALSE,
    FOREIGN KEY (deployment_id, network_code) REFERENCES asset_network(id, network_code),
    FOREIGN KEY (pay_in_id, network_code) REFERENCES pay_in(id, network_code),
    UNIQUE (network_code, transaction_hash, log_index)
);

CREATE INDEX transfer_page_index ON transfer(pay_in_id, recorded_at, id);
CREATE INDEX transfer_deployment_index ON transfer(deployment_id);

CREATE FUNCTION reject_immutable_creation_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Immutable creation evidence cannot be changed' USING ERRCODE = '55000';
END;
$$;

CREATE TRIGGER immutable_payer BEFORE UPDATE OR DELETE ON payer
    FOR EACH ROW EXECUTE FUNCTION reject_immutable_creation_change();
CREATE TRIGGER immutable_metadata BEFORE UPDATE OR DELETE ON pay_in_metadata
    FOR EACH ROW EXECUTE FUNCTION reject_immutable_creation_change();
CREATE TRIGGER immutable_history BEFORE UPDATE OR DELETE ON state_history
    FOR EACH ROW EXECUTE FUNCTION reject_immutable_creation_change();
CREATE TRIGGER immutable_address BEFORE UPDATE OR DELETE ON deposit_address
    FOR EACH ROW EXECUTE FUNCTION reject_immutable_creation_change();
CREATE TRIGGER immutable_notification BEFORE UPDATE OR DELETE ON outbox_notification
    FOR EACH ROW EXECUTE FUNCTION reject_immutable_creation_change();
CREATE TRIGGER immutable_redrive_audit BEFORE UPDATE OR DELETE ON address_request_redrive
    FOR EACH ROW EXECUTE FUNCTION reject_immutable_creation_change();

CREATE FUNCTION protect_pay_in_terms() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(OLD.id, OLD.payer_id, OLD.merchant_id, OLD.deployment_id, OLD.network_code, OLD.client_order_id,
           OLD.expected_amount, OLD.maximum_amount, OLD.decimals, OLD.required_confirmations,
           OLD.country_code, OLD.description, OLD.webhook_url, OLD.created_at, OLD.expires_at)
       IS DISTINCT FROM
       ROW(NEW.id, NEW.payer_id, NEW.merchant_id, NEW.deployment_id, NEW.network_code, NEW.client_order_id,
           NEW.expected_amount, NEW.maximum_amount, NEW.decimals, NEW.required_confirmations,
           NEW.country_code, NEW.description, NEW.webhook_url, NEW.created_at, NEW.expires_at) THEN
        RAISE EXCEPTION 'Agreed pay-in terms are immutable' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER immutable_pay_in_terms BEFORE UPDATE ON pay_in
    FOR EACH ROW EXECUTE FUNCTION protect_pay_in_terms();

CREATE FUNCTION protect_creation_replay() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(OLD.merchant_id, OLD.idempotency_key, OLD.pay_in_id, OLD.fingerprint,
           OLD.normalization_version, OLD.expiration_minutes)
       IS DISTINCT FROM
       ROW(NEW.merchant_id, NEW.idempotency_key, NEW.pay_in_id, NEW.fingerprint,
           NEW.normalization_version, NEW.expiration_minutes)
       OR (OLD.status <> 'PENDING' AND OLD IS DISTINCT FROM NEW) THEN
        RAISE EXCEPTION 'Idempotency identity and completed reply are immutable' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER immutable_creation_replay BEFORE UPDATE ON api_idempotency
    FOR EACH ROW EXECUTE FUNCTION protect_creation_replay();

CREATE FUNCTION protect_address_binding() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.network_code <> NEW.network_code OR OLD.address <> NEW.address
       OR (OLD.pay_in_id IS NOT NULL AND OLD.pay_in_id IS DISTINCT FROM NEW.pay_in_id) THEN
        RAISE EXCEPTION 'Address ownership is permanent' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER immutable_address_binding BEFORE UPDATE ON address_guard
    FOR EACH ROW EXECUTE FUNCTION protect_address_binding();

CREATE FUNCTION protect_used_deployment() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(OLD.id, OLD.asset_code, OLD.network_code, OLD.token_identifier, OLD.deployment_version, OLD.decimals)
           IS DISTINCT FROM ROW(NEW.id, NEW.asset_code, NEW.network_code, NEW.token_identifier, NEW.deployment_version, NEW.decimals) THEN
        RAISE EXCEPTION 'Deployment denomination is immutable' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER immutable_used_deployment BEFORE UPDATE ON asset_network
    FOR EACH ROW EXECUTE FUNCTION protect_used_deployment();

CREATE FUNCTION protect_allocation_work() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.pay_in_id <> NEW.pay_in_id OR OLD.provider_request_id <> NEW.provider_request_id
       OR NEW.total_attempts < OLD.total_attempts OR NEW.lease_token < OLD.lease_token THEN
        RAISE EXCEPTION 'Allocation identity and lifetime progress cannot regress' USING ERRCODE = '55000';
    END IF;
    IF current_user <> pg_get_userbyid((SELECT relowner FROM pg_class WHERE oid = TG_RELID))
       AND (NEW.cycle_attempts < OLD.cycle_attempts
            OR (OLD.status = 'RETRY_EXHAUSTED' AND OLD IS DISTINCT FROM NEW)) THEN
        RAISE EXCEPTION 'Exhausted allocation requires operator redrive' USING ERRCODE = '42501';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER protected_allocation_work BEFORE UPDATE ON address_request
    FOR EACH ROW EXECUTE FUNCTION protect_allocation_work();

CREATE FUNCTION redrive_address_allocation(order_id UUID, incident_reference VARCHAR)
RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    work address_request%ROWTYPE;
BEGIN
    IF incident_reference IS NULL OR incident_reference !~ '^[A-Za-z0-9._:-]{1,64}$' THEN
        RAISE EXCEPTION 'A safe operator incident reference is required' USING ERRCODE = '22023';
    END IF;
    SELECT * INTO STRICT work FROM address_request WHERE pay_in_id = order_id FOR UPDATE;
    IF work.status <> 'RETRY_EXHAUSTED' THEN
        RAISE EXCEPTION 'Only exhausted address allocation can be redriven' USING ERRCODE = '55000';
    END IF;
    INSERT INTO address_request_redrive
        (pay_in_id, operator_reference, previous_token, previous_cycle_attempts, total_attempts)
    VALUES (order_id, incident_reference, work.lease_token, work.cycle_attempts, work.total_attempts);
    UPDATE address_request
       SET status = 'PENDING', cycle_attempts = 0, lease_token = lease_token + 1,
           leased_until = NULL, next_attempt_at = clock_timestamp()
     WHERE pay_in_id = order_id;
END;
$$;
REVOKE ALL ON FUNCTION redrive_address_allocation(UUID, VARCHAR) FROM PUBLIC;

GRANT SELECT, INSERT ON payer, pay_in_metadata, deposit_address, state_history, outbox_notification
    TO tumipay_runtime;
GRANT SELECT, INSERT, UPDATE ON pay_in, api_idempotency, address_request, address_guard
    TO tumipay_runtime;
GRANT SELECT ON transfer, address_request_redrive TO tumipay_runtime;
