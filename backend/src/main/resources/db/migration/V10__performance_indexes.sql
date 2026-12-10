CREATE INDEX ix_outbox_pending ON notification_outbox(status, next_attempt, id);
CREATE INDEX ix_notification_user_archived ON notification(user_id, archived, id);
CREATE INDEX ix_audit_company_time ON audit_event(company_id, created_at, id);
CREATE INDEX ix_audit_company_action ON audit_event(company_id, action, id);
CREATE INDEX ix_idempotency_created_at ON idempotency_record(created_at);
