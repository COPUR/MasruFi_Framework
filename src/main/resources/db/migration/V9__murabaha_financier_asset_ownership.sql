ALTER TABLE msf_murabaha_cases ADD COLUMN financier_asset_owned BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE msf_murabaha_cases ADD COLUMN asset_ownership_recorded_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE msf_murabaha_cases ADD COLUMN asset_ownership_evidence_ref VARCHAR(128);
