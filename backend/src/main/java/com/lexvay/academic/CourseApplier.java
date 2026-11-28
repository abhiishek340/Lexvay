package com.lexvay.academic;

import com.lexvay.academic.SyncReport.Count;
import com.lexvay.program.AddCourseVersionRequest;
import com.lexvay.program.Course;
import com.lexvay.program.CourseService;
import com.lexvay.program.CourseVersion;
import com.lexvay.program.CreateCourseRequest;
import com.lexvay.program.GroupPlacement;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Brings in the courses of an export through {@link CourseService}: a new course is created with its first version, and a
 * course whose catalog year, requirement flag, credits or credit unit differ from its newest version gets a new version
 * (rule 5: the old one stays, and the change event of a course version applies). The code and title of a known course are
 * not versioned; a difference is a warning. Courses join pathway groups as people's do, unless the export states the
 * groups of that program and catalog year (D-601).
 */
@Component
class CourseApplier {

    private final CourseService courses;

    CourseApplier(CourseService courses) {
        this.courses = courses;
    }

    void apply(SyncRun run) {
        for (ExportManifest.Course item : run.manifest().courses()) {
            if (!run.source().inScope(item.programId())) {
                run.report().count(Count.OUT_OF_SCOPE);
                continue;
            }
            run.list(item.id());
            UUID programId = run.program(item.programId(), "The course " + item.id());
            GroupPlacement placement = run.declaresGroups(item.programId(), item.catalogYear()) ? GroupPlacement.NONE : GroupPlacement.AUTOMATIC;
            Optional<UUID> known = run.refs().current(RefKind.COURSE, item.id());
            if (known.isEmpty()) {
                create(run, programId, item, placement);
            } else {
                update(run, run.course(known.get()), item, placement);
            }
        }
    }

    private void create(SyncRun run, UUID programId, ExportManifest.Course item, GroupPlacement placement) {
        String code = item.code().trim();
        if (run.coursesOf(programId).stream().anyMatch(existing -> existing.code().equals(code))) {
            throw new ExportRejected("The course code " + ExportPaths.printable(code) + " of " + item.id()
                    + " already exists in the program and was not brought in by this source");
        }
        Course created = courses.create(programId, item.catalogYear().trim(),
                new CreateCourseRequest(code, item.title().trim(), item.required(), item.credits(), item.creditUnit()), placement);
        run.remember(created);
        run.refs().add(RefKind.COURSE, item.id(), null, created.id());
        run.report().count(Count.COURSES_CREATED);
    }

    private void update(SyncRun run, Course stored, ExportManifest.Course item, GroupPlacement placement) {
        if (!stored.code().equals(item.code().trim()) || !stored.title().equals(item.title().trim())) {
            run.report().warn("Course " + item.id() + " has another code or title than the course already brought in; they are not versioned and stay as they were");
        }
        CourseVersion newest = stored.versions().get(stored.versions().size() - 1);
        if (matches(newest, item)) {
            run.report().count(Count.COURSES_UNCHANGED);
            return;
        }
        Course updated = courses.addVersion(stored.id(),
                new AddCourseVersionRequest(item.catalogYear().trim(), item.required(), item.credits(), item.creditUnit(), null), placement);
        run.remember(updated);
        run.report().count(Count.COURSE_VERSIONS_ADDED);
    }

    private static boolean matches(CourseVersion version, ExportManifest.Course item) {
        return version.catalogYear().equals(item.catalogYear().trim()) && version.required() == item.required()
                && version.creditUnit() == item.creditUnit() && Numbers.same(version.credits(), item.credits());
    }
}
