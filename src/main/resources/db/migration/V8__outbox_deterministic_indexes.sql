CREATE INDEX IF NOT EXISTS idx_msf_outbox_time_id ON msf_outbox_events (ce_time, ce_id);
CREATE INDEX IF NOT EXISTS idx_msf_outbox_partition_time_id ON msf_outbox_events (partition_key, ce_time, ce_id);
CREATE INDEX IF NOT EXISTS idx_msf_outbox_mandate_time_id ON msf_outbox_events (mandate_id, ce_time, ce_id);
