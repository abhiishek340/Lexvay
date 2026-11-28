-- A signed determination names the pathway groups it was assessed against (AC-1b, product rule 6).
-- Pathway groups are created and retired, never edited (D-586), so a group id names an exact version and the set of a
-- program's active group ids is the version of its pathway. An assessment records the set it evaluated; signing refuses
-- when the set has changed since and snapshots it for the determination, as it does for course versions (D-664).
-- Migration numbers follow merge order: RG-3 (V030) and AC-2b (V031) go first, so this is V032.

CREATE TABLE assessment_pathway_group (
  assessment_id     uuid NOT NULL REFERENCES assessment(id),
  pathway_group_id  uuid NOT NULL REFERENCES pathway_group(id),
  tenant_id         uuid NOT NULL REFERENCES tenant(id),
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid,
  PRIMARY KEY (assessment_id, pathway_group_id)
);

CREATE TABLE determination_pathway_group (
  determination_id  uuid NOT NULL REFERENCES determination(id),
  pathway_group_id  uuid NOT NULL REFERENCES pathway_group(id),
  tenant_id         uuid NOT NULL REFERENCES tenant(id),
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid,
  PRIMARY KEY (determination_id, pathway_group_id)
);

-- Product rule 7, as for every tenant table (V002).
DO $$
DECLARE t text;
BEGIN
  FOREACH t IN ARRAY ARRAY['assessment_pathway_group', 'determination_pathway_group']
  LOOP
    EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
    EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
    EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
    EXECUTE format('CREATE INDEX %I ON %I (tenant_id)', t || '_tenant_idx', t);
  END LOOP;
END $$;

-- Product rule 5: no row of these tables is updated or deleted.
CREATE TRIGGER assessment_pathway_group_immutable BEFORE UPDATE OR DELETE ON assessment_pathway_group FOR EACH ROW EXECUTE FUNCTION forbid_change();
CREATE TRIGGER determination_pathway_group_immutable BEFORE UPDATE OR DELETE ON determination_pathway_group FOR EACH ROW EXECUTE FUNCTION forbid_change();

-- A group's members are fixed when the group is made (D-669): adding a course to a pathway makes a new group that replaces
-- the old one, which keeps "a group id names an exact version" true. created_tx is the transaction that made the group, and the
-- trigger lets members in only from that transaction. A transaction id is not reused, so no later transaction can append.
ALTER TABLE pathway_group ADD COLUMN created_tx xid8 NOT NULL DEFAULT pg_current_xact_id();
ALTER TABLE pathway_group ADD COLUMN replaces_group_id uuid REFERENCES pathway_group(id);

CREATE FUNCTION pathway_group_course_append_only() RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pathway_group g WHERE g.id = NEW.group_id AND g.created_tx = pg_current_xact_id()) THEN
    RAISE EXCEPTION 'pathway_group_course is immutable: the members of a group are fixed in the transaction that creates it';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER pathway_group_course_members_fixed BEFORE INSERT ON pathway_group_course
  FOR EACH ROW EXECUTE FUNCTION pathway_group_course_append_only();

-- A pathway change event: old_id and new_id are both the id of the group (the new one, for COURSE_ADDED), and pathway_change
-- says whether it was added, retired, or replaced by a group with one more course (the sentence on the Changes screen needs
-- it). It is set for this kind only.
ALTER TABLE change_event DROP CONSTRAINT change_event_kind_check;
ALTER TABLE change_event ADD CONSTRAINT change_event_kind_check CHECK (kind IN ('RULE_VERSION', 'COURSE_VERSION', 'PATHWAY'));
ALTER TABLE change_event ADD COLUMN pathway_change text CHECK (pathway_change IN ('ADDED', 'RETIRED', 'COURSE_ADDED'));
ALTER TABLE change_event ADD CONSTRAINT change_event_pathway_change_matches_kind CHECK ((kind = 'PATHWAY') = (pathway_change IS NOT NULL));
