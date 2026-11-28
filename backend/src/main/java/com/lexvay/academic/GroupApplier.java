package com.lexvay.academic;

import com.lexvay.academic.SyncReport.Count;
import com.lexvay.pathway.CreatePathwayGroupRequest;
import com.lexvay.pathway.PathwayService;
import com.lexvay.pathway.PathwayView;
import com.lexvay.pathway.RetirePathwayGroupRequest;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Brings in the graduation groups an export states, through {@link PathwayService}. A group is never edited (D-586): one
 * that differs from what the export now says is retired with the export as the reason and added again, and the id then
 * stands for the new group. A group a person retired is not brought back; that is a warning. An export states no citation,
 * so a group from an export has none until a person adds a group that has one.
 */
@Component
class GroupApplier {

    private final PathwayService pathways;

    GroupApplier(PathwayService pathways) {
        this.pathways = pathways;
    }

    void apply(SyncRun run) {
        for (ExportManifest.Group item : run.manifest().pathwayGroups()) {
            if (!run.source().inScope(item.programId())) {
                run.report().count(Count.OUT_OF_SCOPE);
                continue;
            }
            run.list(item.id());
            UUID programId = run.program(item.programId(), "The group " + item.id());
            List<UUID> courseIds = item.courseIds().stream().map(id -> run.course(id, "The group " + item.id())).toList();
            CreatePathwayGroupRequest request = new CreatePathwayGroupRequest(item.catalogYear().trim(), item.label().trim(),
                    item.kind(), item.minCount(), item.minCredits(), courseIds, null);
            Optional<UUID> known = run.refs().current(RefKind.PATHWAY_GROUP, item.id());
            if (known.isEmpty()) {
                add(run, programId, item, request);
                run.report().count(Count.GROUPS_CREATED);
                continue;
            }
            Optional<PathwayService.ActiveGroup> active = pathways.activeGroup(known.get());
            if (active.isEmpty()) {
                run.report().warn("Group " + item.id() + " was retired by a person and is not added again");
                run.report().count(Count.GROUPS_UNCHANGED);
            } else if (matches(active.get(), item, courseIds)) {
                run.report().count(Count.GROUPS_UNCHANGED);
            } else {
                pathways.retire(known.get(), new RetirePathwayGroupRequest("Replaced by the academic export " + run.manifest().exportId()));
                add(run, programId, item, request);
                run.report().count(Count.GROUPS_REPLACED);
            }
        }
    }

    private void add(SyncRun run, UUID programId, ExportManifest.Group item, CreatePathwayGroupRequest request) {
        run.refs().add(RefKind.PATHWAY_GROUP, item.id(), null, pathways.add(programId, request));
    }

    /** Whether the group in force says what the export says: year, label, kind, minimum and courses. */
    private static boolean matches(PathwayService.ActiveGroup active, ExportManifest.Group item, List<UUID> courseIds) {
        PathwayView.Group stored = active.group();
        Set<UUID> members = new HashSet<>();
        stored.members().forEach(member -> members.add(member.courseId()));
        return active.catalogYear().equals(item.catalogYear().trim()) && stored.label().equals(item.label().trim())
                && stored.kind() == item.kind() && Objects.equals(stored.minCount(), item.minCount())
                && Numbers.same(stored.minCredits(), item.minCredits()) && members.equals(new HashSet<>(courseIds));
    }
}
