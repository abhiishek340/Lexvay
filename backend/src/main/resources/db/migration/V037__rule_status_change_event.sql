-- A cited law that stops being in force reopens the signed determinations that cite it (LAW-7).
-- One change event per rule version and cause, of the new kind RULE_STATUS. Its old_id and new_id are both the id of the rule
-- version (as both are the program's for a withdrawal, V036). The event keeps what the register and the Changes screen say
-- without reading anything that could change: the word for the cause (the recorded legal status, or EXPIRED when the end date
-- passed under a final status), the date it applies from, and the status row it rests on. That row is null when the version's
-- own creation values carry the end date, because no correction was ever recorded. The table stays append-only: only its status
-- changes (V003), and the new columns are set when the event is made.

ALTER TABLE change_event DROP CONSTRAINT change_event_kind_check;
ALTER TABLE change_event ADD CONSTRAINT change_event_kind_check
  CHECK (kind IN ('RULE_VERSION', 'COURSE_VERSION', 'PATHWAY', 'WITHDRAWAL', 'RULE_STATUS'));
ALTER TABLE change_event ADD COLUMN rule_status text
  CHECK (rule_status IN ('PROPOSED', 'SUPERSEDED', 'REPEALED', 'WITHDRAWN', 'UNKNOWN', 'EXPIRED'));
ALTER TABLE change_event ADD COLUMN rule_status_on date;
ALTER TABLE change_event ADD COLUMN rule_version_status_id uuid REFERENCES rule_version_status(id);
ALTER TABLE change_event ADD CONSTRAINT change_event_rule_status_matches_kind
  CHECK ((kind = 'RULE_STATUS') = (rule_status IS NOT NULL));
ALTER TABLE change_event ADD CONSTRAINT change_event_rule_status_is_whole
  CHECK ((rule_status IS NULL) = (rule_status_on IS NULL) AND (rule_status IS NOT NULL OR rule_version_status_id IS NULL));

-- The nightly expiry check queues one job per tenant. It finds the tenants under the transaction-local worker flag
-- (D-013), like the other schedulers: the flag opens this one read of the tenant table and nothing else.
CREATE POLICY worker_due_select ON tenant FOR SELECT
  USING (current_setting('lexvay.worker', true) = 'on');
