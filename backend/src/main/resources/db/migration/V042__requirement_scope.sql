-- Requirement scope (LAW-3). A state's rule mixes what a degree program teaches with conditions that come after the degree or
-- attach to the applicant, and a program's documents can only ever show the first. Each requirement now says which it is:
--   PROGRAM_EDUCATION       the program itself teaches, requires or holds it: assessed, mapped, counted by the signing gate
--   APPLICANT_CONDITION     a condition on the person (a background check, a residency rule)
--   POST_DEGREE             something that happens after the degree (an examination, supervised hours worked after graduation)
--   OUTSIDE_EVIDENCE_SCOPE  anything else a curriculum could never show
-- Only PROGRAM_EDUCATION is assessed; the others get no mapping and are listed beside the determination as not assessed.
--
-- The scope and the citation that places the requirement there are part of the list a person approves, so they are immutable with it
-- (product rule 5): a correction is a new rule version, and the signed determination names the rule version (rule 6), so the versions
-- hash does not change. Both columns are null in a list nobody has approved yet; the model only proposes, and approval needs both.

-- The backfill updates rows of every tenant and of approved rule versions, so for the duration of this migration the owner is exempt
-- from row-level security and the approval lock is off, as in V012. Both are restored below, in the same transaction.
ALTER TABLE requirement NO FORCE ROW LEVEL SECURITY;
ALTER TABLE requirement DISABLE TRIGGER requirement_locked;

ALTER TABLE requirement
  ADD COLUMN scope       text CHECK (scope IN ('PROGRAM_EDUCATION', 'APPLICANT_CONDITION', 'POST_DEGREE', 'OUTSIDE_EVIDENCE_SCOPE')),
  ADD COLUMN scope_basis text CHECK (scope_basis IS NULL OR length(btrim(scope_basis)) > 0);

-- Every requirement before LAW-3 was treated as program education.
UPDATE requirement SET scope = 'PROGRAM_EDUCATION',
                       scope_basis = 'Set by migration: every requirement before LAW-3 was treated as program education'
WHERE scope IS NULL;

ALTER TABLE requirement ENABLE TRIGGER requirement_locked;
ALTER TABLE requirement FORCE ROW LEVEL SECURITY;

-- A list is approved only when every requirement has both (the service refuses first, with a message that names them; this is the
-- backstop for any other path to the column).
CREATE FUNCTION rule_version_approval_needs_scope() RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
  IF OLD.requirements_approved_at IS NULL AND NEW.requirements_approved_at IS NOT NULL AND EXISTS (
       SELECT 1 FROM requirement r WHERE r.rule_version_id = NEW.id AND (r.scope IS NULL OR r.scope_basis IS NULL)) THEN
    RAISE EXCEPTION 'Lexvay: every requirement needs a scope and its citation before the list is approved' USING ERRCODE = 'LX001';
  END IF;
  RETURN NEW;
END $$;

CREATE TRIGGER rule_version_approval_scope BEFORE UPDATE ON rule_version FOR EACH ROW EXECUTE FUNCTION rule_version_approval_needs_scope();

-- A requirement that is not program education gets no mapping row. RequirementScope and Requirement.assessed() are the definition in
-- code; this is the one place the database repeats it, so that no path can map what is not assessed.
CREATE FUNCTION mapping_only_for_assessed_requirement() RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM requirement r WHERE r.id = NEW.requirement_id AND r.scope = 'PROGRAM_EDUCATION') THEN
    RAISE EXCEPTION 'Lexvay: a requirement that is not program education is not assessed and gets no mapping' USING ERRCODE = 'LX001';
  END IF;
  RETURN NEW;
END $$;

CREATE TRIGGER mapping_assessed_requirement BEFORE INSERT ON mapping FOR EACH ROW EXECUTE FUNCTION mapping_only_for_assessed_requirement();
