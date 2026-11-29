package com.lexvay.academic;

import com.lexvay.change.WithdrawnRecord;
import com.lexvay.program.Course;
import com.lexvay.program.CourseRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The state of one sync while it applies an export: the source, the manifest, the ids already mapped, the report, the ids
 * the manifest lists, the courses read so far and the courses and documents it withdrew. Each kind of record has an applier that works on it.
 */
final class SyncRun {

    private final AcademicSource source;
    private final ExportManifest manifest;
    private final SyncRefs refs;
    private final SyncReport report = new SyncReport();
    private final CourseRepository courseRepository;
    private final Set<String> listed = new HashSet<>();
    private final Set<String> groupYears = new HashSet<>();
    private final Map<UUID, Course> courses = new LinkedHashMap<>();
    private final Set<UUID> programsRead = new HashSet<>();
    private final Map<String, String> programOfCourse = new HashMap<>();
    private final List<WithdrawnRecord> withdrawnRecords = new ArrayList<>();

    SyncRun(AcademicSource source, ExportManifest manifest, SyncRefs refs, CourseRepository courseRepository) {
        this.source = source;
        this.manifest = manifest;
        this.refs = refs;
        this.courseRepository = courseRepository;
        manifest.courses().forEach(course -> programOfCourse.put(course.id(), course.programId()));
        manifest.pathwayGroups().stream().filter(group -> source.inScope(group.programId()))
                .forEach(group -> groupYears.add(groupYear(group.programId(), group.catalogYear())));
    }

    AcademicSource source() {
        return source;
    }

    ExportManifest manifest() {
        return manifest;
    }

    SyncRefs refs() {
        return refs;
    }

    SyncReport report() {
        return report;
    }

    /** Notes a course or a document this sync withdrew, for the signed determinations that cite it (AC-2d). */
    void withdrew(WithdrawnRecord record) {
        withdrawnRecords.add(record);
    }

    /** The courses and documents this sync withdrew. */
    List<WithdrawnRecord> withdrawnRecords() {
        return withdrawnRecords;
    }

    /** Notes that the manifest lists the id. An id the institution withdrew earlier cannot be listed again (D-604). */
    void list(String externalId) {
        if (refs.isWithdrawn(externalId)) {
            throw new ExportRejected("The id " + ExportPaths.printable(externalId)
                    + " was withdrawn by an earlier export and cannot be listed again; a record that comes back needs a new id");
        }
        listed.add(externalId);
    }

    /** The program the manifest says a course it lists belongs to; empty for a course the manifest does not list. */
    Optional<String> programOfListedCourse(String courseExternalId) {
        return Optional.ofNullable(programOfCourse.get(courseExternalId));
    }

    /** Whether the manifest states the pathway groups of this program and catalog year; their courses are then not placed on their own. */
    boolean declaresGroups(String programExternalId, String catalogYear) {
        return groupYears.contains(groupYear(programExternalId, catalogYear));
    }

    /** The program an item refers to, which the export lists or this source brought in before. */
    UUID program(String programExternalId, String reference) {
        return refs.current(RefKind.PROGRAM, programExternalId).orElseThrow(() -> new ExportRejected(
                reference + " refers to the program " + ExportPaths.printable(programExternalId) + ", which this source has not brought in"));
    }

    UUID course(String courseExternalId, String reference) {
        return refs.current(RefKind.COURSE, courseExternalId).orElseThrow(() -> new ExportRejected(
                reference + " refers to the course " + ExportPaths.printable(courseExternalId) + ", which this source has not brought in"));
    }

    /** The courses of a program, read once; the ones this sync creates are added with {@link #remember}. */
    Collection<Course> coursesOf(UUID programId) {
        if (programsRead.add(programId)) {
            courseRepository.findByProgram(programId).forEach(this::remember);
        }
        return courses.values().stream().filter(course -> course.programId().equals(programId)).toList();
    }

    Course course(UUID courseId) {
        return courses.computeIfAbsent(courseId, id -> courseRepository.findById(id).orElseThrow());
    }

    void remember(Course course) {
        courses.put(course.id(), course);
    }

    private static String groupYear(String programExternalId, String catalogYear) {
        return programExternalId + '\u0000' + catalogYear.trim();
    }

    /** What this source brought in that the manifest does not list and the institution has not withdrawn. */
    List<ExternalRefRepository.Ref> unlistedIds() {
        return refs.idsInUse().stream().filter(ref -> !listed.contains(ref.externalId()) && !refs.isWithdrawn(ref.externalId())).toList();
    }
}
