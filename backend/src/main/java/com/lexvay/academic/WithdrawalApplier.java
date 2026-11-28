package com.lexvay.academic;

import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Records what the institution withdrew. Only {@code deletedIds} withdraw anything; a record missing from a full export is
 * reported and nothing more (D-602). A withdrawal is a tombstone row. The record, its versions and its documents stay,
 * because they are immutable (rule 5), and the tombstone is how they are shown as withdrawn.
 */
@Component
class WithdrawalApplier {

    void apply(SyncRun run) {
        for (String id : run.manifest().deletedIds()) {
            Optional<RefKind> kind = run.refs().kindOf(id);
            if (kind.isEmpty()) {
                run.report().warn("The id " + id + " withdrawn by the export is not one this source brought in");
            } else if (!run.refs().isWithdrawn(id)) {
                run.refs().withdraw(id, run.manifest().exportId());
                run.report().withdrawn(kind.get(), id);
            }
        }
    }
}
