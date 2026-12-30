-- When the upload started. Used to clear away uploads that never finished.
ALTER TABLE files ADD COLUMN created_at TIMESTAMPTZ NOT NULL DEFAULT now();
