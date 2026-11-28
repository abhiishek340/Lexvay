-- Withdrawals are read where the withdrawn record is read (AC-2b): a program, a course, a document or a pathway group
-- asks "has an export withdrawn me?" by its own id. The lookups of the program views, the pathway statement and the
-- passage search all take this index (tenant_id is the row-level security predicate, then the kind and the entity).
CREATE INDEX academic_tombstone_entity_idx ON academic_tombstone (tenant_id, kind, entity_id);
