-- Export provenance (AC-2c). A program, course or document an academic export created says which sync created it, so a view
-- can name the source and the export ("From <source label>, export <id>").
--
-- The column is nullable: a reference written before this migration stays null, and its origin reads as the source alone
-- (D-679). Nothing is backfilled by guesswork. Every reference written from now on names its sync; the sync row is written
-- last in the sync's transaction, so the key is checked when the transaction commits.
ALTER TABLE external_ref
  ADD COLUMN academic_sync_id uuid REFERENCES academic_sync(id) DEFERRABLE INITIALLY DEFERRED;

-- A view asks "which export created me?" by the id of its own record: the first reference (the lowest seq) to the entity.
-- tenant_id leads because it is the row-level security predicate. The unique index of V029 starts with the source and
-- cannot serve a lookup by entity.
CREATE INDEX external_ref_entity_idx ON external_ref (tenant_id, kind, entity_id, seq);
