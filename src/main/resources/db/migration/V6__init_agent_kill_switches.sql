CREATE TABLE msf_agent_kill_switches (
    agent_id VARCHAR(64) PRIMARY KEY,
    engaged BOOLEAN NOT NULL DEFAULT FALSE,
    reason VARCHAR(512) NOT NULL,
    updated_by VARCHAR(64) NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    engaged_at TIMESTAMP WITH TIME ZONE,
    released_at TIMESTAMP WITH TIME ZONE,
    version BIGINT NOT NULL DEFAULT 0
);

CREATE INDEX idx_msf_agent_kill_switches_engaged ON msf_agent_kill_switches (engaged, updated_at);
