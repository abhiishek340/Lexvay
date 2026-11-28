-- A withdrawn course or document reopens the signed determinations whose evidence cites it (AC-2d).
-- One change event per academic sync and program, of the new kind WITHDRAWAL. Its old_id and new_id are both the id of the
-- program (as both are the group's for a pathway change, V032). It names the export, the sync that wrote the tombstones and
-- the institution's own ids of the courses and documents the program's signed determinations cited. The table stays
-- append-only: only its status changes (V003), and the new columns are set when the event is made.
-- V034 is AC-2c's, so this is V035.

ALTER TABLE change_event DROP CONSTRAINT change_event_kind_check;
ALTER TABLE change_event ADD CONSTRAINT change_event_kind_check CHECK (kind IN ('RULE_VERSION', 'COURSE_VERSION', 'PATHWAY', 'WITHDRAWAL'));
ALTER TABLE change_event ADD COLUMN export_id text CHECK (length(export_id) BETWEEN 1 AND 200);
ALTER TABLE change_event ADD COLUMN academic_sync_id uuid REFERENCES academic_sync(id);
ALTER TABLE change_event ADD COLUMN withdrawn_ids text[] CHECK (cardinality(withdrawn_ids) >= 1);
ALTER TABLE change_event ADD CONSTRAINT change_event_withdrawal_matches_kind CHECK ((kind = 'WITHDRAWAL') = (export_id IS NOT NULL));
ALTER TABLE change_event ADD CONSTRAINT change_event_withdrawal_is_whole CHECK (
  (export_id IS NULL) = (academic_sync_id IS NULL) AND (export_id IS NULL) = (withdrawn_ids IS NULL));
