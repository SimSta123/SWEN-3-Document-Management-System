CREATE TABLE access_import.access_logs (
    source TEXT NOT NULL,
    event_id TEXT NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    external_user_id TEXT NOT NULL,
    external_document_id TEXT NOT NULL,
    action TEXT NOT NULL,
    PRIMARY KEY (source, event_id)
);