package com.lexvay.academic;

import com.lexvay.academic.SyncReport.Count;
import com.lexvay.program.CreateProgramRequest;
import com.lexvay.program.Program;
import com.lexvay.program.ProgramService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Brings in the programs of an export through {@link ProgramService}, so each is audited as any program is. A program has no
 * jurisdiction in an export (D-599), and one that is already known is not changed: a difference is a warning for a person.
 */
@Component
class ProgramApplier {

    private final ProgramService programs;

    ProgramApplier(ProgramService programs) {
        this.programs = programs;
    }

    void apply(SyncRun run) {
        for (ExportManifest.Program item : run.manifest().programs()) {
            if (!run.source().inScope(item.id())) {
                run.report().count(Count.OUT_OF_SCOPE);
                continue;
            }
            run.list(item.id());
            Optional<UUID> known = run.refs().current(RefKind.PROGRAM, item.id());
            if (known.isEmpty()) {
                Program created = programs.create(new CreateProgramRequest(item.name(), item.licenseType(), item.catalogYear(), List.of()));
                run.refs().add(RefKind.PROGRAM, item.id(), null, created.id());
                run.report().count(Count.PROGRAMS_CREATED);
                continue;
            }
            Program stored = programs.get(known.get());
            if (!stored.name().equals(item.name().trim()) || !stored.licenseType().equals(item.licenseType().trim())
                    || !stored.catalogYear().equals(item.catalogYear().trim())) {
                run.report().warn("Program " + item.id() + " differs from the program already brought in; a program is not changed by an export");
            }
            run.report().count(Count.PROGRAMS_UNCHANGED);
        }
    }
}
