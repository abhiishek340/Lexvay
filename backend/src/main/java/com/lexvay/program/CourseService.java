package com.lexvay.program;

import com.lexvay.audit.AuditService;
import com.lexvay.change.ChangeService;
import com.lexvay.common.NotFoundException;
import com.lexvay.auth.CurrentUser;
import com.lexvay.common.TenantContext;
import com.lexvay.pathway.PathwayService;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CourseService {

    private final CourseRepository courses;
    private final ProgramService programs;
    private final AuditService audit;
    private final ChangeService changes;
    private final PathwayService pathways;

    public CourseService(CourseRepository courses, ProgramService programs, AuditService audit, ChangeService changes,
                         PathwayService pathways) {
        this.courses = courses;
        this.programs = programs;
        this.audit = audit;
        this.changes = changes;
        this.pathways = pathways;
    }

    /** A new catalog-year version of a course (spec section 7). Defaults to superseding the newest version (D-068). */
    @Transactional
    public Course addVersion(UUID courseId, AddCourseVersionRequest request) {
        return addVersion(courseId, request, GroupPlacement.AUTOMATIC);
    }

    /** {@link #addVersion(UUID, AddCourseVersionRequest)} for a caller that places the course itself; the actor may be the system. */
    @Transactional
    public Course addVersion(UUID courseId, AddCourseVersionRequest request, GroupPlacement placement) {
        Course course = courses.findById(courseId).orElseThrow(() -> new NotFoundException("Course not found"));
        CourseVersion previous;
        if (request.supersedesId() != null) {
            previous = course.versions().stream().filter(v -> v.id().equals(request.supersedesId())).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("The superseded version does not belong to this course"));
        } else {
            previous = course.versions().get(course.versions().size() - 1);
        }
        if (course.versions().stream().anyMatch(v -> previous.id().equals(v.supersedesId()))) {
            throw new IllegalArgumentException("That version has already been superseded");
        }
        UUID tenantId = TenantContext.require();
        UUID actor = CurrentUser.idOrNull();
        UUID versionId = UUID.randomUUID();
        courses.insertVersion(versionId, tenantId, courseId, request.catalogYear().trim(), request.required(), request.credits(),
                request.creditUnit(), previous.id(), actor);
        UUID eventId = changes.onCourseVersionAdded(previous.id(), versionId, course.code());
        Map<String, Object> detail = new LinkedHashMap<>(Map.of("courseVersionId", versionId.toString(),
                "supersedesId", previous.id().toString(), "catalogYear", request.catalogYear().trim(), "required", request.required(),
                "changeEventId", eventId.toString()));
        putCredits(detail, request.credits(), request.creditUnit());
        if (placement == GroupPlacement.AUTOMATIC) {
            putPlacement(detail, pathways.place(course.programId(), request.catalogYear().trim(), courseId, request.required()));
        }
        audit.record("COURSE_VERSION_ADDED", "course", courseId, detail);
        return courses.findById(courseId).orElseThrow();
    }

    /** Creates a course and its first version for the program's catalog year (D-039). */
    @Transactional
    public Course create(UUID programId, CreateCourseRequest request) {
        return create(programId, programs.get(programId).catalogYear(), request, GroupPlacement.AUTOMATIC);
    }

    /**
     * Creates a course whose first version is for {@code catalogYear}, which an export may state differently from the
     * program's own. A caller that places the course in the pathway groups itself passes {@link GroupPlacement#NONE}. The
     * actor is the signed-in user, or the system when an export sync creates it.
     */
    @Transactional
    public Course create(UUID programId, String catalogYear, CreateCourseRequest request, GroupPlacement placement) {
        programs.get(programId);
        UUID tenantId = TenantContext.require();
        UUID actor = CurrentUser.idOrNull();
        UUID courseId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        courses.insertCourse(courseId, tenantId, programId, request.code().trim(), request.title().trim(), actor);
        courses.insertVersion(versionId, tenantId, courseId, catalogYear, request.required(), request.credits(),
                request.creditUnit(), null, actor);
        Map<String, Object> detail = new LinkedHashMap<>(Map.of(
                "programId", programId.toString(), "code", request.code().trim(), "title", request.title().trim(),
                "required", request.required(), "courseVersionId", versionId.toString()));
        putCredits(detail, request.credits(), request.creditUnit());
        if (placement == GroupPlacement.AUTOMATIC) {
            putPlacement(detail, pathways.place(programId, catalogYear, courseId, request.required()));
        }
        audit.record("COURSE_CREATED", "course", courseId, detail);
        return courses.findById(courseId).orElseThrow();
    }

    /** The pathway group the course joined is audited with the course. */
    private static void putPlacement(Map<String, Object> detail, Optional<PathwayService.Placement> placement) {
        placement.ifPresent(p -> {
            detail.put("pathwayGroupId", p.groupId().toString());
            detail.put("pathwayGroup", p.label());
        });
    }

    /** Credits are audited when recorded; a version without them says nothing about them. */
    private static void putCredits(Map<String, Object> detail, BigDecimal credits, CreditUnit unit) {
        if (credits != null) {
            detail.put("credits", credits.toPlainString());
            detail.put("creditUnit", unit.name());
        }
    }

    @Transactional(readOnly = true)
    public List<Course> list(UUID programId) {
        programs.get(programId);
        return courses.findByProgram(programId);
    }
}
