CREATE FUNCTION reject_ledger_record_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Ledger records are append-only: % rows cannot be updated or deleted', TG_TABLE_NAME
        USING ERRCODE = '55000';
END;
$$;

CREATE FUNCTION reject_custody_inbox_record_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Custody inbox audit records are immutable: % rows cannot be updated or deleted', TG_TABLE_NAME
        USING ERRCODE = '55000';
END;
$$;

CREATE FUNCTION reject_outbox_record_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Notification outbox records are immutable: % rows cannot be updated or deleted', TG_TABLE_NAME
        USING ERRCODE = '55000';
END;
$$;

CREATE OR REPLACE TRIGGER immutable_ledger_account BEFORE UPDATE OR DELETE ON ledger_account
    FOR EACH ROW EXECUTE FUNCTION reject_ledger_record_change();
CREATE OR REPLACE TRIGGER immutable_journal_entry BEFORE UPDATE OR DELETE ON journal_entry
    FOR EACH ROW EXECUTE FUNCTION reject_ledger_record_change();
CREATE OR REPLACE TRIGGER immutable_ledger_posting BEFORE UPDATE OR DELETE ON ledger_posting
    FOR EACH ROW EXECUTE FUNCTION reject_ledger_record_change();

CREATE OR REPLACE TRIGGER immutable_event_conflict BEFORE UPDATE OR DELETE ON custody_event_conflict
    FOR EACH ROW EXECUTE FUNCTION reject_custody_inbox_record_change();
CREATE OR REPLACE TRIGGER immutable_custody_event_redrive BEFORE UPDATE OR DELETE ON custody_event_redrive
    FOR EACH ROW EXECUTE FUNCTION reject_custody_inbox_record_change();

CREATE OR REPLACE TRIGGER immutable_notification BEFORE UPDATE OR DELETE ON outbox_notification
    FOR EACH ROW EXECUTE FUNCTION reject_outbox_record_change();
CREATE OR REPLACE TRIGGER immutable_notification_attempt BEFORE UPDATE OR DELETE ON notification_attempt
    FOR EACH ROW EXECUTE FUNCTION reject_outbox_record_change();
CREATE OR REPLACE TRIGGER immutable_notification_redrive BEFORE UPDATE OR DELETE ON notification_redrive
    FOR EACH ROW EXECUTE FUNCTION reject_outbox_record_change();
