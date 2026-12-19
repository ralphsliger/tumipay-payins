CREATE OR REPLACE FUNCTION verify_journal_entry(checked_entry UUID) RETURNS void LANGUAGE plpgsql AS $$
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
        IF NOT EXISTS (SELECT 1 FROM transfer
                       WHERE network_code = entry.network_code
                         AND transaction_hash = entry.transaction_hash
                         AND log_index = entry.log_index
                         AND pay_in_id = entry.pay_in_id
                         AND amount = entry.amount) THEN
            RAISE EXCEPTION 'Settlement % must identify a recorded transfer of its order', checked_entry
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

CREATE INDEX ledger_posting_account_amount_index ON ledger_posting(account_id) INCLUDE (side, amount);
DROP INDEX ledger_posting_account_index;

CREATE INDEX custody_event_lease_index ON custody_event(leased_until, id)
    WHERE status = 'PENDING' AND leased_until IS NOT NULL;

DROP INDEX pay_in_deployment_index;
DROP INDEX transfer_deployment_index;
