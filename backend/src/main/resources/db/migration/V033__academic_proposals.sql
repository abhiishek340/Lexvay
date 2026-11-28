-- Proposed academic facts from a catalog document (AC-3). A deterministic reader proposes courses, credits, choice groups
-- and hours from the stored text of a catalog page; every proposal carries a quote that was verified against the stored page
-- (product rule 2). A person accepts or rejects each one, and only acceptance changes anything (rule 1).
-- Migration numbers follow merge order: V030 (RG-3), V031 (AC-2b) and V032 (AC-1b) come first, so this is V033.

CREATE TABLE academic_proposal (
  id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id       uuid NOT NULL REFERENCES tenant(id),
  program_id      uuid NOT NULL REFERENCES program(id),
  document_id     uuid NOT NULL REFERENCES document(id),
  page_number     integer NOT NULL CHECK (page_number >= 1),
  kind            text NOT NULL CHECK (kind IN ('PROGRAM_TOTAL_CREDITS', 'REQUIRED_COURSE', 'CHOICE_GROUP', 'PRACTICUM_HOURS',
                                                 'INTERNSHIP_HOURS', 'COURSE_DESCRIPTION')),
  -- What the page says, as the reader parsed it. Numbers are decimals read from the page, never computed (rule 3).
  payload         jsonb NOT NULL,
  -- The exact text of the page the proposal rests on, and where it sits in that page's stored text.
  quote           text NOT NULL CHECK (length(btrim(quote)) > 0),
  char_start      integer NOT NULL CHECK (char_start >= 0),
  char_end        integer NOT NULL,
  -- The reader's own label. A new reading of the same page is a new parser version, so it adds rows and changes none.
  parser_version  text NOT NULL CHECK (length(btrim(parser_version)) > 0),
  created_at      timestamptz NOT NULL DEFAULT now(),
  created_by      uuid REFERENCES app_user(id),
  CONSTRAINT academic_proposal_span CHECK (char_end > char_start),
  FOREIGN KEY (document_id, page_number) REFERENCES document_page (document_id, page_number),
  -- A repeated or retried reading of a page adds nothing.
  CONSTRAINT academic_proposal_unique_reading UNIQUE (document_id, parser_version, kind, page_number, char_start, char_end)
);

-- The proposals of a program, oldest first (ProposalRepository.LIST).
CREATE INDEX academic_proposal_program_idx ON academic_proposal (program_id, created_at, id);

-- One decision per proposal: the key is the proposal.
CREATE TABLE academic_proposal_decision (
  proposal_id  uuid PRIMARY KEY REFERENCES academic_proposal(id),
  tenant_id    uuid NOT NULL REFERENCES tenant(id),
  decision     text NOT NULL CHECK (decision IN ('ACCEPTED', 'REJECTED')),
  reason       text CHECK (length(reason) <= 500),
  decided_by   uuid NOT NULL REFERENCES app_user(id),
  decided_at   timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT academic_proposal_rejection_has_reason CHECK (decision = 'ACCEPTED' OR coalesce(length(btrim(reason)), 0) > 0)
);

-- What an accepted proposal made or matched: the link from a course, a pathway group or a program fact back to the proposal.
CREATE TABLE academic_proposal_entity (
  proposal_id  uuid NOT NULL REFERENCES academic_proposal_decision(proposal_id),
  tenant_id    uuid NOT NULL REFERENCES tenant(id),
  entity_kind  text NOT NULL CHECK (entity_kind IN ('COURSE', 'PATHWAY_GROUP', 'PROGRAM_FACT')),
  entity_id    uuid NOT NULL,
  -- CREATED: the proposal made it. MATCHED: it already existed with the same content and nothing was written.
  outcome      text NOT NULL CHECK (outcome IN ('CREATED', 'MATCHED')),
  PRIMARY KEY (proposal_id, entity_kind, entity_id)
);

-- Product rule 7, as for every tenant table (V002).
DO $$
DECLARE t text;
BEGIN
  FOREACH t IN ARRAY ARRAY['academic_proposal', 'academic_proposal_decision', 'academic_proposal_entity']
  LOOP
    EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
    EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
    EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
    EXECUTE format('CREATE INDEX %I ON %I (tenant_id)', t || '_tenant_idx', t);
  END LOOP;
END $$;

-- Product rule 5: no row of these tables is updated or deleted.
CREATE TRIGGER academic_proposal_immutable BEFORE UPDATE OR DELETE ON academic_proposal FOR EACH ROW EXECUTE FUNCTION forbid_change();
CREATE TRIGGER academic_proposal_decision_immutable BEFORE UPDATE OR DELETE ON academic_proposal_decision FOR EACH ROW EXECUTE FUNCTION forbid_change();
CREATE TRIGGER academic_proposal_entity_immutable BEFORE UPDATE OR DELETE ON academic_proposal_entity FOR EACH ROW EXECUTE FUNCTION forbid_change();
