CREATE TABLE msf_agent_kill_switches (
    agent_id VARCHAR(64) PRIMARY KEY,
    engaged BOOLEAN NOT NULL DEFAULT FALSE,
    reason VARCHAR(500) NOT NULL,
    engaged_by VARCHAR(64) NOT NULL,
    engaged_at TIMESTAMP WITH TIME ZONE NOT NULL,
    released_by VARCHAR(64),
    released_at TIMESTAMP WITH TIME ZONE,
    version BIGINT NOT NULL DEFAULT 0
);
