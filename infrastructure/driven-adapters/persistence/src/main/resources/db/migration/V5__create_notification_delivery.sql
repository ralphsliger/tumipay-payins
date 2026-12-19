CREATE TABLE notification_delivery (
    notification_id UUID PRIMARY KEY REFERENCES outbox_notification(id),
    pay_in_id UUID NOT NULL REFERENCES pay_in(id),
    sequence BIGINT NOT NULL CHECK (sequence > 0),
    status VARCHAR(16) NOT NULL CHECK (
        status IN ('PENDING', 'IN_FLIGHT', 'DELIVERED', 'FAILED', 'EXHAUSTED')
    ),
    attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    lease_token BIGINT NOT NULL DEFAULT 0 CHECK (lease_token >= 0),
    leased_until TIMESTAMPTZ,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    last_failure VARCHAR(32),
    delivered_at TIMESTAMPTZ,
    UNIQUE (pay_in_id, sequence),
    CONSTRAINT notification_delivery_lease CHECK ((status = 'IN_FLIGHT') = (leased_until IS NOT NULL)),
    CONSTRAINT notification_delivery_completion CHECK ((status = 'DELIVERED') = (delivered_at IS NOT NULL))
);

CREATE INDEX notification_delivery_due_index ON notification_delivery(next_attempt_at, notification_id)
    WHERE status = 'PENDING';
CREATE INDEX notification_delivery_lease_index ON notification_delivery(leased_until, notification_id)
    WHERE status = 'IN_FLIGHT';
CREATE INDEX notification_delivery_stuck_index ON notification_delivery(status, next_attempt_at)
    WHERE status IN ('FAILED', 'EXHAUSTED');

CREATE TABLE notification_attempt (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    notification_id UUID NOT NULL REFERENCES notification_delivery(notification_id),
    attempt INTEGER NOT NULL CHECK (attempt > 0),
    lease_token BIGINT NOT NULL CHECK (lease_token > 0),
    outcome VARCHAR(16) NOT NULL CHECK (outcome IN ('DELIVERED', 'RETRY', 'FAILED')),
    http_status SMALLINT CHECK (http_status BETWEEN 100 AND 599),
    failure_category VARCHAR(32) CHECK (
        failure_category IN (
            'TRANSPORT', 'HTTP_STATUS', 'REDIRECT', 'DESTINATION_REJECTED', 'SIGNING_KEY_UNAVAILABLE'
        )
    ),
    finished_at TIMESTAMPTZ NOT NULL,
    UNIQUE (notification_id, lease_token),
    CONSTRAINT notification_attempt_category CHECK ((outcome = 'DELIVERED') = (failure_category IS NULL))
);

CREATE TABLE notification_redrive (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    notification_id UUID NOT NULL REFERENCES notification_delivery(notification_id),
    redriven_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    operator_name VARCHAR(128) NOT NULL DEFAULT session_user,
    operator_reference VARCHAR(64) NOT NULL,
    previous_status VARCHAR(16) NOT NULL,
    previous_attempts INTEGER NOT NULL,
    previous_token BIGINT NOT NULL
);

CREATE TABLE custody_event_redrive (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    receipt_id UUID NOT NULL REFERENCES custody_event(id),
    redriven_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    operator_name VARCHAR(128) NOT NULL DEFAULT session_user,
    operator_reference VARCHAR(64) NOT NULL,
    previous_status VARCHAR(16) NOT NULL,
    previous_disposition VARCHAR(32),
    previous_attempts INTEGER NOT NULL
);

CREATE INDEX custody_event_conflict_claim_index ON custody_event_conflict(claimed_destination)
    WHERE claimed_destination IS NOT NULL;
CREATE INDEX custody_event_stuck_index ON custody_event(status, received_at)
    WHERE status IN ('EXHAUSTED', 'QUARANTINED');

CREATE TRIGGER immutable_notification_attempt BEFORE UPDATE OR DELETE ON notification_attempt
    FOR EACH ROW EXECUTE FUNCTION reject_immutable_creation_change();
CREATE TRIGGER immutable_notification_redrive BEFORE UPDATE OR DELETE ON notification_redrive
    FOR EACH ROW EXECUTE FUNCTION reject_immutable_creation_change();
CREATE TRIGGER immutable_custody_event_redrive BEFORE UPDATE OR DELETE ON custody_event_redrive
    FOR EACH ROW EXECUTE FUNCTION reject_immutable_creation_change();

CREATE FUNCTION protect_notification_delivery() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Notification deliveries are permanent' USING ERRCODE = '55000';
    END IF;
    IF ROW(OLD.notification_id, OLD.pay_in_id, OLD.sequence)
           IS DISTINCT FROM ROW(NEW.notification_id, NEW.pay_in_id, NEW.sequence)
       OR NEW.lease_token < OLD.lease_token
       OR (OLD.status = 'DELIVERED' AND OLD IS DISTINCT FROM NEW) THEN
        RAISE EXCEPTION 'Delivery identity, fencing and completion cannot regress' USING ERRCODE = '55000';
    END IF;
    IF current_user <> pg_get_userbyid((SELECT relowner FROM pg_class WHERE oid = TG_RELID))
       AND (NEW.attempts < OLD.attempts
            OR (OLD.status IN ('FAILED', 'EXHAUSTED') AND OLD IS DISTINCT FROM NEW)) THEN
        RAISE EXCEPTION 'Stopped notification requires operator redrive' USING ERRCODE = '42501';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER protected_notification_delivery BEFORE UPDATE OR DELETE ON notification_delivery
    FOR EACH ROW EXECUTE FUNCTION protect_notification_delivery();

CREATE FUNCTION schedule_notification_delivery() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO notification_delivery (notification_id, pay_in_id, sequence, status, next_attempt_at)
    SELECT NEW.id, NEW.pay_in_id, NEW.sequence, 'PENDING', history.changed_at
    FROM state_history history WHERE history.id = NEW.history_id;
    RETURN NEW;
END;
$$;
CREATE TRIGGER scheduled_notification_delivery AFTER INSERT ON outbox_notification
    FOR EACH ROW EXECUTE FUNCTION schedule_notification_delivery();

INSERT INTO notification_delivery (notification_id, pay_in_id, sequence, status, next_attempt_at)
SELECT notification.id, notification.pay_in_id, notification.sequence, 'PENDING', history.changed_at
FROM outbox_notification notification
JOIN state_history history ON history.id = notification.history_id;

CREATE FUNCTION safe_incident_reference(incident_reference VARCHAR) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    IF incident_reference IS NULL OR incident_reference !~ '^[A-Za-z0-9._:-]{1,64}$' THEN
        RAISE EXCEPTION 'A safe operator incident reference is required' USING ERRCODE = '22023';
    END IF;
END;
$$;

CREATE FUNCTION redrive_notification(notification UUID, incident_reference VARCHAR)
RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    work notification_delivery%ROWTYPE;
BEGIN
    PERFORM safe_incident_reference(incident_reference);
    SELECT * INTO STRICT work FROM notification_delivery WHERE notification_id = notification FOR UPDATE;
    IF work.status NOT IN ('FAILED', 'EXHAUSTED') THEN
        RAISE EXCEPTION 'Only failed or exhausted notifications can be redriven' USING ERRCODE = '55000';
    END IF;
    INSERT INTO notification_redrive
        (notification_id, operator_reference, previous_status, previous_attempts, previous_token)
    VALUES (notification, incident_reference, work.status, work.attempts, work.lease_token);
    UPDATE notification_delivery
       SET status = 'PENDING', attempts = 0, lease_token = lease_token + 1, leased_until = NULL,
           next_attempt_at = clock_timestamp()
     WHERE notification_id = notification;
END;
$$;

CREATE FUNCTION redrive_custody_event(receipt UUID, incident_reference VARCHAR)
RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    work custody_event%ROWTYPE;
BEGIN
    PERFORM safe_incident_reference(incident_reference);
    SELECT * INTO STRICT work FROM custody_event WHERE id = receipt FOR UPDATE;
    IF work.status NOT IN ('EXHAUSTED', 'QUARANTINED') THEN
        RAISE EXCEPTION 'Only exhausted or quarantined receipts can be redriven' USING ERRCODE = '55000';
    END IF;
    INSERT INTO custody_event_redrive
        (receipt_id, operator_reference, previous_status, previous_disposition, previous_attempts)
    VALUES (receipt, incident_reference, work.status, work.disposition, work.attempts);
    UPDATE custody_event
       SET status = 'PENDING', disposition = NULL, processed_at = NULL, attempts = 0,
           lease_token = NULL, leased_until = NULL, next_attempt_at = clock_timestamp()
     WHERE id = receipt;
END;
$$;

REVOKE ALL ON FUNCTION safe_incident_reference(VARCHAR) FROM PUBLIC;
REVOKE ALL ON FUNCTION redrive_notification(UUID, VARCHAR) FROM PUBLIC;
REVOKE ALL ON FUNCTION redrive_custody_event(UUID, VARCHAR) FROM PUBLIC;

GRANT SELECT, INSERT, UPDATE ON notification_delivery TO tumipay_runtime;
GRANT SELECT, INSERT ON notification_attempt TO tumipay_runtime;
GRANT SELECT ON notification_redrive, custody_event_redrive TO tumipay_runtime;
