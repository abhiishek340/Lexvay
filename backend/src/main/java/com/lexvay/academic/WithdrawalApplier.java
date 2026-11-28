package com.lexvay.academic;

import com.lexvay.academic.ExternalRefRepository.Tombstone;
import com.lexvay.change.WithdrawnRecord;
import com.lexvay.pathway.PathwayService;
import com.lexvay.pathway.RetirePathwayGroupRequest;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Records what the institution withdrew. Only {@code deletedIds} withdraw anything; a record missing from a full export is
 * reported and nothing more (D-602). A withdrawal is a tombstone row. The record, its versions and its documents stay,
 * because they are immutable (rule 5), and the tombstone is how they are shown as withdrawn and left out of what is
 * assessed from then on (AC-2b). A pathway group is also retired through the retire path of a person's action, with the
 * export as the reason, so the group's history says why it stopped counting (D-655). The courses and documents it withdrew are
 * kept on the run, so the sync can reopen the signed determinations that cite them (AC-2d).
 */
@Component
class WithdrawalApplier {

    private final PathwayService pathways;

    WithdrawalApplier(PathwayService pathways) {
        this.pathways = pathways;
    }

    void apply(SyncRun run) {
        for (String id : run.manifest().deletedIds()) {
            Optional<RefKind> kind = run.refs().kindOf(id);
            if (kind.isEmpty()) {
                run.report().warn("The id " + id + " withdrawn by the export is not one this source brought in");
            } else if (!run.refs().isWithdrawn(id)) {
                Tombstone tombstone = run.refs().withdraw(id, run.manifest().exportId());
                run.report().withdrawn(kind.get(), id);
                switch (kind.get()) {
                    case PATHWAY_GROUP -> retire(tombstone, run.manifest().exportId());
                    case COURSE -> run.withdrew(new WithdrawnRecord(WithdrawnRecord.Kind.COURSE, tombstone.entityId(), id));
                    case DOCUMENT -> run.withdrew(new WithdrawnRecord(WithdrawnRecord.Kind.DOCUMENT, tombstone.entityId(), id));
                    case PROGRAM -> { }
                }
            }
        }
    }

    /** A group a person already retired has nothing left to retire. */
    private void retire(Tombstone group, String exportId) {
        if (pathways.activeGroup(group.entityId()).isPresent()) {
            pathways.retire(group.entityId(), new RetirePathwayGroupRequest("Withdrawn by the academic export " + exportId));
        }
    }
}
