CREATE TABLE files (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    s3_key       TEXT         NOT NULL UNIQUE,
    name         VARCHAR(255) NOT NULL,
    content_type VARCHAR(255) NOT NULL,
    size         BIGINT       NOT NULL,
    -- Empty until the file is confirmed to be in S3.
    uploaded_at  TIMESTAMPTZ
);
