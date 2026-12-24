CREATE TABLE users (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- Always stored in lower case.
    email         VARCHAR(254) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Empty only for files uploaded before accounts existed; nobody can see those until they are assigned.
ALTER TABLE files ADD COLUMN owner_id BIGINT REFERENCES users (id);
CREATE INDEX files_owner_id_idx ON files (owner_id);
