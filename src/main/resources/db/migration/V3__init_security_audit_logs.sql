CREATE TABLE msf_security_audit_logs (
    audit_id VARCHAR(64) PRIMARY KEY,
    event_type VARCHAR(64) NOT NULL,
    entity_id VARCHAR(128) NOT NULL,
    actor_id VARCHAR(128) NOT NULL,
    fapi_interaction_id VARCHAR(128),
    traceparent VARCHAR(128) NOT NULL,
    ip_fingerprint VARCHAR(64),
    ip_present BOOLEAN NOT NULL,
    user_agent VARCHAR(256),
    outcome VARCHAR(32) NOT NULL,
    detail_summary VARCHAR(512) NOT NULL,
    metadata_json VARCHAR(4000) NOT NULL,
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_msf_audit_occurred_at ON msf_security_audit_logs (occurred_at);
CREATE INDEX idx_msf_audit_actor_id ON msf_security_audit_logs (actor_id, occurred_at);
CREATE INDEX idx_msf_audit_event_type ON msf_security_audit_logs (event_type, occurred_at);
CREATE INDEX idx_msf_audit_entity_id ON msf_security_audit_logs (entity_id, occurred_at);
