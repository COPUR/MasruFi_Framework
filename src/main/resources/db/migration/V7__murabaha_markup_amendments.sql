ALTER TABLE msf_murabaha_cases ADD COLUMN markup_amended_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE msf_murabaha_cases ADD COLUMN markup_amendment_count INTEGER NOT NULL DEFAULT 0 CHECK (markup_amendment_count >= 0);
