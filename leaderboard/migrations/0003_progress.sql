-- Existing submissions are final. An active game keeps only its latest snapshot.
ALTER TABLE scores ADD COLUMN in_progress INTEGER NOT NULL DEFAULT 0 CHECK (in_progress IN (0, 1));
