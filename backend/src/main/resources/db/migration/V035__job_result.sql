-- A job's typed result (JOB-1, D-716). A job that has something to report when it succeeds stores it with its completion, so
-- a screen reads the job instead of the audit log. The column is a small JSON object whose "type" names the job type, and it
-- exists only on a DONE job. Job rows are updatable by design (status, attempts, error), so no trigger is added; the job
-- table's row-level security is unchanged and the new column falls under the same policies.
ALTER TABLE job ADD COLUMN result jsonb;
ALTER TABLE job ADD CONSTRAINT job_result_shape
  CHECK (result IS NULL OR (status = 'DONE' AND jsonb_typeof(result) = 'object' AND result ? 'type'));
