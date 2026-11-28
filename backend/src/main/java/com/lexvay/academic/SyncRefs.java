package com.lexvay.academic;

import com.lexvay.academic.ExternalRefRepository.Ref;
import com.lexvay.academic.ExternalRefRepository.Tombstone;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Every ref and tombstone of one source, read once when a sync starts and kept in step with what the sync writes, so
 * mapping an id never costs a query. Each ref the sync writes names the sync, so a view can say which export created a
 * record (AC-2c). One id names one thing in a source (D-600): asking for an id as another kind than it
 * was first used for is a refusal.
 */
final class SyncRefs {

    private final ExternalRefRepository repository;
    private final UUID tenantId;
    private final UUID sourceId;
    private final UUID syncId;
    private final Map<String, List<Ref>> byId = new HashMap<>();
    private final Set<String> withdrawn = new HashSet<>();

    SyncRefs(ExternalRefRepository repository, UUID tenantId, UUID sourceId, UUID syncId) {
        this.repository = repository;
        this.tenantId = tenantId;
        this.sourceId = sourceId;
        this.syncId = syncId;
        repository.refs(sourceId).forEach(ref -> byId.computeIfAbsent(ref.externalId(), id -> new ArrayList<>()).add(ref));
        repository.tombstones(sourceId).forEach(tombstone -> withdrawn.add(tombstone.externalId()));
    }

    /** The record the id stands for now: the newest one, which is the only one for everything but a replaced group. */
    Optional<UUID> current(RefKind kind, String externalId) {
        return newest(kind, externalId).map(Ref::entityId);
    }

    /** The document that holds version {@code version} of the institution's document. */
    Optional<UUID> document(String externalId, int version) {
        return refsOf(RefKind.DOCUMENT, externalId).stream().filter(ref -> ref.version() == version).findFirst().map(Ref::entityId);
    }

    /** The highest version of the document this source has brought in; 0 when there is none. */
    int newestDocumentVersion(String externalId) {
        return refsOf(RefKind.DOCUMENT, externalId).stream().mapToInt(Ref::version).max().orElse(0);
    }

    void add(RefKind kind, String externalId, Integer version, UUID entityId) {
        refsOf(kind, externalId);
        Ref ref = new Ref(kind, externalId, version, entityId);
        repository.insertRef(tenantId, sourceId, syncId, ref);
        byId.computeIfAbsent(externalId, id -> new ArrayList<>()).add(ref);
    }

    boolean isWithdrawn(String externalId) {
        return withdrawn.contains(externalId);
    }

    /** What the id stands for in this source, if it has been used. */
    Optional<RefKind> kindOf(String externalId) {
        return byId.getOrDefault(externalId, List.of()).stream().findFirst().map(Ref::kind);
    }

    /** Records that the institution withdrew what the id stands for, and says what that was. Nothing is deleted (product rule 5). */
    Tombstone withdraw(String externalId, String exportId) {
        Ref newest = byId.get(externalId).get(byId.get(externalId).size() - 1);
        Tombstone tombstone = new Tombstone(newest.kind(), newest.externalId(), newest.entityId());
        repository.insertTombstone(tenantId, sourceId, tombstone, exportId);
        withdrawn.add(externalId);
        return tombstone;
    }

    /** One entry per id the source has brought in: its kind and id. */
    List<Ref> idsInUse() {
        return byId.values().stream().map(refs -> refs.get(refs.size() - 1)).toList();
    }

    private Optional<Ref> newest(RefKind kind, String externalId) {
        List<Ref> refs = refsOf(kind, externalId);
        return refs.isEmpty() ? Optional.empty() : Optional.of(refs.get(refs.size() - 1));
    }

    private List<Ref> refsOf(RefKind kind, String externalId) {
        List<Ref> refs = byId.getOrDefault(externalId, List.of());
        if (!refs.isEmpty() && refs.get(0).kind() != kind) {
            throw new ExportRejected("The id " + ExportPaths.printable(externalId) + " already stands for a "
                    + refs.get(0).kind().name().toLowerCase().replace('_', ' ') + " in this source, so it cannot stand for a "
                    + kind.name().toLowerCase().replace('_', ' '));
        }
        return refs;
    }
}
