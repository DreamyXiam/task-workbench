CREATE INDEX ix_audit_company_id ON audit_event(company_id, id);
CREATE INDEX ix_user_scope_company_dept ON user_scope(company_id, dept_id, enabled, employment_status);
CREATE INDEX ix_record_kind_status ON business_record(kind, status, id);
