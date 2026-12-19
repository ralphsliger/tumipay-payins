CREATE OR REPLACE FUNCTION protect_used_deployment() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(OLD.id, OLD.asset_code, OLD.network_code, OLD.token_identifier, OLD.deployment_version,
           OLD.decimals, OLD.max_amount)
       IS DISTINCT FROM
       ROW(NEW.id, NEW.asset_code, NEW.network_code, NEW.token_identifier, NEW.deployment_version,
           NEW.decimals, NEW.max_amount) THEN
        RAISE EXCEPTION 'Deployment denomination is immutable' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;

ALTER TABLE asset_network
    ADD CONSTRAINT asset_network_denomination_unique UNIQUE (id, decimals, max_amount);
ALTER TABLE pay_in
    ADD CONSTRAINT pay_in_agreed_denomination
        FOREIGN KEY (deployment_id, decimals, maximum_amount)
        REFERENCES asset_network(id, decimals, max_amount);

ALTER TABLE custody_event_conflict
    ADD COLUMN claimed_event_type VARCHAR(32) CHECK (
        claimed_event_type IN ('TRANSFER_DETECTED', 'CONFIRMATIONS_UPDATED', 'TRANSFER_REORGED')
    ),
    ADD COLUMN claimed_destination VARCHAR(42) CHECK (claimed_destination ~ '^0x[0-9a-f]{40}$'),
    ADD COLUMN claimed_amount NUMERIC(78, 0) CHECK (
        claimed_amount > 0 AND
        claimed_amount <= 115792089237316195423570985008687907853269984665640564039457584007913129639935
    ),
    ADD COLUMN claimed_deployment_id UUID REFERENCES asset_network(id),
    ADD COLUMN claimed_block_number BIGINT CHECK (claimed_block_number >= 0),
    ADD COLUMN claimed_occurred_at TIMESTAMPTZ,
    ADD CONSTRAINT custody_event_conflict_claim_complete CHECK (
        (claimed_event_type IS NULL) = (claimed_destination IS NULL) AND
        (claimed_destination IS NULL) = (claimed_amount IS NULL) AND
        (claimed_amount IS NULL) = (claimed_block_number IS NULL) AND
        (claimed_block_number IS NULL) = (claimed_occurred_at IS NULL) AND
        (claimed_deployment_id IS NULL OR claimed_destination IS NOT NULL)
    );

ALTER TABLE pay_in DROP CONSTRAINT pay_in_state_check;
ALTER TABLE pay_in ADD CONSTRAINT pay_in_state_check CHECK (
    state IN ('CREATED', 'AWAITING_PAYMENT', 'DETECTED', 'CONFIRMED', 'SETTLED', 'EXPIRED', 'ON_HOLD',
              'FAILED')
);
ALTER TABLE pay_in DROP CONSTRAINT pay_in_candidate_state;
ALTER TABLE pay_in ADD CONSTRAINT pay_in_candidate_state CHECK (
    state NOT IN ('DETECTED', 'CONFIRMED', 'SETTLED') OR candidate_transaction_hash IS NOT NULL
);

ALTER TABLE state_history DROP CONSTRAINT state_history_state_check;
ALTER TABLE state_history ADD CONSTRAINT state_history_state_check CHECK (
    state IN ('CREATED', 'AWAITING_PAYMENT', 'DETECTED', 'CONFIRMED', 'SETTLED', 'EXPIRED', 'ON_HOLD',
              'FAILED')
);
ALTER TABLE state_history DROP CONSTRAINT state_history_financial_effect_check;
ALTER TABLE state_history ADD CONSTRAINT state_history_financial_effect_check CHECK (
    financial_effect = 'NONE' OR
    (financial_effect = 'SETTLEMENT' AND state = 'SETTLED') OR
    (financial_effect = 'REVERSAL' AND state = 'ON_HOLD')
);
CREATE UNIQUE INDEX state_history_financial_effect_unique
    ON state_history(pay_in_id, financial_effect) WHERE financial_effect <> 'NONE';

CREATE TABLE ledger_account (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    account_type VARCHAR(32) NOT NULL CHECK (account_type IN ('CUSTODY_ASSET', 'MERCHANT_LIABILITY')),
    deployment_id UUID NOT NULL REFERENCES asset_network(id),
    merchant_id UUID REFERENCES merchant(id),
    CONSTRAINT ledger_account_owner CHECK (
        (account_type = 'MERCHANT_LIABILITY') = (merchant_id IS NOT NULL)
    )
);
CREATE UNIQUE INDEX ledger_custody_account_unique
    ON ledger_account(deployment_id) WHERE account_type = 'CUSTODY_ASSET';
CREATE UNIQUE INDEX ledger_liability_account_unique
    ON ledger_account(merchant_id, deployment_id) WHERE account_type = 'MERCHANT_LIABILITY';

CREATE TRIGGER immutable_ledger_account BEFORE UPDATE OR DELETE ON ledger_account
    FOR EACH ROW EXECUTE FUNCTION reject_immutable_creation_change();

INSERT INTO ledger_account(account_type, deployment_id)
SELECT 'CUSTODY_ASSET', id FROM asset_network;
INSERT INTO ledger_account(account_type, deployment_id, merchant_id)
SELECT 'MERCHANT_LIABILITY', a.id, m.id FROM asset_network a CROSS JOIN merchant m;

CREATE FUNCTION provision_deployment_accounts() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO ledger_account(account_type, deployment_id) VALUES ('CUSTODY_ASSET', NEW.id);
    INSERT INTO ledger_account(account_type, deployment_id, merchant_id)
    SELECT 'MERCHANT_LIABILITY', NEW.id, m.id FROM merchant m;
    RETURN NEW;
END;
$$;
CREATE TRIGGER provisioned_deployment_accounts AFTER INSERT ON asset_network
    FOR EACH ROW EXECUTE FUNCTION provision_deployment_accounts();

CREATE FUNCTION provision_merchant_accounts() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO ledger_account(account_type, deployment_id, merchant_id)
    SELECT 'MERCHANT_LIABILITY', a.id, NEW.id FROM asset_network a;
    RETURN NEW;
END;
$$;
CREATE TRIGGER provisioned_merchant_accounts AFTER INSERT ON merchant
    FOR EACH ROW EXECUTE FUNCTION provision_merchant_accounts();

CREATE TABLE journal_entry (
    id UUID PRIMARY KEY,
    kind VARCHAR(16) NOT NULL CHECK (kind IN ('SETTLEMENT', 'REVERSAL')),
    pay_in_id UUID NOT NULL,
    merchant_id UUID NOT NULL,
    deployment_id UUID NOT NULL,
    network_code VARCHAR(32) NOT NULL,
    transaction_hash VARCHAR(66) NOT NULL CHECK (transaction_hash ~ '^0x[0-9a-f]{64}$'),
    log_index INTEGER NOT NULL CHECK (log_index >= 0),
    amount NUMERIC(78, 0) NOT NULL CHECK (
        amount > 0 AND
        amount <= 115792089237316195423570985008687907853269984665640564039457584007913129639935
    ),
    reverses_entry_id UUID UNIQUE REFERENCES journal_entry(id),
    recorded_at TIMESTAMPTZ NOT NULL,
    FOREIGN KEY (pay_in_id, merchant_id) REFERENCES pay_in(id, merchant_id),
    FOREIGN KEY (deployment_id, network_code) REFERENCES asset_network(id, network_code),
    CONSTRAINT journal_entry_reversal_reference CHECK (
        (kind = 'REVERSAL') = (reverses_entry_id IS NOT NULL) AND reverses_entry_id IS DISTINCT FROM id
    )
);
CREATE UNIQUE INDEX journal_settlement_per_pay_in
    ON journal_entry(pay_in_id) WHERE kind = 'SETTLEMENT';
CREATE UNIQUE INDEX journal_settlement_per_transfer
    ON journal_entry(network_code, transaction_hash, log_index) WHERE kind = 'SETTLEMENT';

CREATE TABLE ledger_posting (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    entry_id UUID NOT NULL REFERENCES journal_entry(id),
    account_id UUID NOT NULL REFERENCES ledger_account(id),
    side VARCHAR(8) NOT NULL CHECK (side IN ('DEBIT', 'CREDIT')),
    amount NUMERIC(78, 0) NOT NULL CHECK (
        amount > 0 AND
        amount <= 115792089237316195423570985008687907853269984665640564039457584007913129639935
    ),
    CONSTRAINT ledger_posting_one_per_side UNIQUE (entry_id, side)
);
CREATE INDEX ledger_posting_account_index ON ledger_posting(account_id);

ALTER TABLE pay_in
    ADD COLUMN settlement_entry_id UUID UNIQUE
        REFERENCES journal_entry(id) DEFERRABLE INITIALLY DEFERRED,
    ADD COLUMN reversal_entry_id UUID UNIQUE
        REFERENCES journal_entry(id) DEFERRABLE INITIALLY DEFERRED,
    ADD CONSTRAINT pay_in_settled_reference CHECK (state <> 'SETTLED' OR settlement_entry_id IS NOT NULL),
    ADD CONSTRAINT pay_in_reversal_reference CHECK (
        reversal_entry_id IS NULL OR settlement_entry_id IS NOT NULL
    );

CREATE FUNCTION protect_settlement_reference() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (OLD.settlement_entry_id IS NOT NULL
            AND OLD.settlement_entry_id IS DISTINCT FROM NEW.settlement_entry_id)
       OR (OLD.reversal_entry_id IS NOT NULL
            AND OLD.reversal_entry_id IS DISTINCT FROM NEW.reversal_entry_id) THEN
        RAISE EXCEPTION 'Settlement references are permanent' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER permanent_settlement_reference BEFORE UPDATE ON pay_in
    FOR EACH ROW EXECUTE FUNCTION protect_settlement_reference();

CREATE TRIGGER immutable_journal_entry BEFORE UPDATE OR DELETE ON journal_entry
    FOR EACH ROW EXECUTE FUNCTION reject_immutable_creation_change();
CREATE TRIGGER immutable_ledger_posting BEFORE UPDATE OR DELETE ON ledger_posting
    FOR EACH ROW EXECUTE FUNCTION reject_immutable_creation_change();

CREATE FUNCTION verify_journal_entry(checked_entry UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    entry journal_entry%ROWTYPE;
    original journal_entry%ROWTYPE;
    debit RECORD;
    credit RECORD;
    legs INTEGER;
    owner RECORD;
BEGIN
    SELECT * INTO entry FROM journal_entry WHERE id = checked_entry;
    SELECT count(*) INTO legs FROM ledger_posting WHERE entry_id = checked_entry;
    SELECT p.account_id, p.amount, a.account_type, a.deployment_id, a.merchant_id INTO debit
    FROM ledger_posting p JOIN ledger_account a ON a.id = p.account_id
    WHERE p.entry_id = checked_entry AND p.side = 'DEBIT';
    SELECT p.account_id, p.amount, a.account_type, a.deployment_id, a.merchant_id INTO credit
    FROM ledger_posting p JOIN ledger_account a ON a.id = p.account_id
    WHERE p.entry_id = checked_entry AND p.side = 'CREDIT';
    IF legs <> 2 OR debit.account_id IS NULL OR credit.account_id IS NULL
       OR debit.amount <> entry.amount OR credit.amount <> entry.amount
       OR debit.deployment_id <> entry.deployment_id OR credit.deployment_id <> entry.deployment_id THEN
        RAISE EXCEPTION 'Journal % must have one debit and one credit of its amount and deployment',
            checked_entry USING ERRCODE = '23514';
    END IF;
    SELECT merchant_id, deployment_id, expected_amount, settlement_entry_id, reversal_entry_id
    INTO owner FROM pay_in WHERE id = entry.pay_in_id;
    IF entry.kind = 'SETTLEMENT' THEN
        IF debit.account_type <> 'CUSTODY_ASSET' OR credit.account_type <> 'MERCHANT_LIABILITY'
           OR credit.merchant_id <> entry.merchant_id
           OR owner.deployment_id <> entry.deployment_id OR owner.expected_amount <> entry.amount
           OR owner.settlement_entry_id IS DISTINCT FROM entry.id THEN
            RAISE EXCEPTION 'Settlement % does not match its order and accounts', checked_entry
                USING ERRCODE = '23514';
        END IF;
    ELSE
        SELECT * INTO original FROM journal_entry WHERE id = entry.reverses_entry_id;
        IF original.kind <> 'SETTLEMENT' OR original.pay_in_id <> entry.pay_in_id
           OR original.merchant_id <> entry.merchant_id OR original.deployment_id <> entry.deployment_id
           OR original.amount <> entry.amount OR original.network_code <> entry.network_code
           OR original.transaction_hash <> entry.transaction_hash
           OR original.log_index <> entry.log_index
           OR debit.account_id <> (SELECT account_id FROM ledger_posting
                                   WHERE entry_id = original.id AND side = 'CREDIT')
           OR credit.account_id <> (SELECT account_id FROM ledger_posting
                                    WHERE entry_id = original.id AND side = 'DEBIT')
           OR owner.reversal_entry_id IS DISTINCT FROM entry.id THEN
            RAISE EXCEPTION 'Reversal % must exactly invert its original settlement', checked_entry
                USING ERRCODE = '23514';
        END IF;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM state_history
                   WHERE pay_in_id = entry.pay_in_id AND financial_effect = entry.kind) THEN
        RAISE EXCEPTION 'Journal % requires its order history transition', checked_entry
            USING ERRCODE = '23514';
    END IF;
END;
$$;

CREATE FUNCTION verify_inserted_entry() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM verify_journal_entry(NEW.id);
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER balanced_journal_entry AFTER INSERT ON journal_entry
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION verify_inserted_entry();

CREATE FUNCTION verify_posted_entry() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM verify_journal_entry(NEW.entry_id);
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER balanced_ledger_posting AFTER INSERT ON ledger_posting
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION verify_posted_entry();

GRANT SELECT ON ledger_account TO tumipay_runtime;
GRANT SELECT, INSERT ON journal_entry, ledger_posting TO tumipay_runtime;
