-- Existing PDFs predate worker progress reporting.
ALTER TABLE documents ADD COLUMN extraction_stage VARCHAR(24) NOT NULL DEFAULT 'UNKNOWN';
ALTER TABLE documents ADD COLUMN summary_request_id UUID;
ALTER TABLE documents ADD COLUMN summary_pending BOOLEAN NOT NULL DEFAULT FALSE;
