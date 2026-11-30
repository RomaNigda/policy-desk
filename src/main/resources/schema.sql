CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS policy_versions (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    document_key TEXT NOT NULL,
    version INTEGER NOT NULL CHECK (version > 0),
    source_path TEXT NOT NULL,
    effective_from DATE NOT NULL,
    effective_to DATE,
    UNIQUE (document_key, version),
    CHECK (effective_to IS NULL OR effective_to > effective_from)
);

CREATE TABLE IF NOT EXISTS policy_chunks (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    version_id BIGINT NOT NULL REFERENCES policy_versions (id) ON DELETE CASCADE,
    section_index INTEGER NOT NULL CHECK (section_index > 0),
    heading TEXT NOT NULL,
    content TEXT NOT NULL,
    embedding VECTOR(1024) NOT NULL,
    UNIQUE (version_id, section_index)
);

-- Migrate a database created before switching the embedding model to bge-m3.
DO '
BEGIN
    IF EXISTS (
        SELECT 1
        FROM pg_attribute
        WHERE attrelid = ''policy_chunks''::regclass
          AND attname = ''embedding''
          AND atttypmod = 1536
    ) THEN
        ALTER TABLE policy_chunks ALTER COLUMN embedding TYPE VECTOR(1024);
    END IF;
END;
';
