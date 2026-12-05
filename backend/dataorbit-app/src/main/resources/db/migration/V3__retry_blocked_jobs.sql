-- Reconciliation and controlled manual retry (handbook chapters 11 and 18).
--
-- A job that startup reconciliation failed because the evidence it left could not be verified is
-- marked retry_blocked: its files are kept for review, and no manual retry may overlap it.
-- Never edit this file after merge (ADR-0001); add a new version instead.

ALTER TABLE processing_jobs
    ADD COLUMN retry_blocked BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE processing_jobs
    ADD CONSTRAINT processing_jobs_retry_blocked_only_failed CHECK (NOT retry_blocked OR state = 'FAILED');
