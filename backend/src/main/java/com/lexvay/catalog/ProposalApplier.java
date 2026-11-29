package com.lexvay.catalog;

import com.lexvay.catalog.Proposal.Applied;
import com.lexvay.catalog.Proposal.EntityKind;
import com.lexvay.catalog.Proposal.Effect;
import com.lexvay.catalog.ProposalPayload.ChoiceGroup;
import com.lexvay.catalog.ProposalPayload.Hours;
import com.lexvay.catalog.ProposalPayload.Member;
import com.lexvay.catalog.ProposalPayload.RequiredCourse;
import com.lexvay.catalog.ProposalPayload.TotalCredits;
import com.lexvay.common.ConflictException;
import com.lexvay.pathway.CreatePathwayGroupRequest;
import com.lexvay.pathway.PathwayService;
import com.lexvay.pathway.PathwayView;
import com.lexvay.program.Course;
import com.lexvay.program.CourseService;
import com.lexvay.program.CreateCourseRequest;
import com.lexvay.program.CreateProgramFactRequest;
import com.lexvay.program.CreditUnit;
import com.lexvay.program.GroupPlacement;
import com.lexvay.program.Program;
import com.lexvay.program.ProgramFact;
import com.lexvay.program.ProgramFactService;
import com.lexvay.program.ProgramService;
import com.lexvay.rule.NumericField;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Applies an accepted proposal through the services a person's own action uses, in the caller's transaction (AC-3, D-609). A
 * course goes through {@link CourseService}, a choice group through {@link PathwayService}, a total or hours as a program fact
 * through {@link ProgramFactService}, which verifies the quote again. Nothing that exists is changed: a record that already
 * says the same is matched, a record that says something else refuses the whole decision (rule 5), and a credits range is
 * never narrowed to a number (rule 3), so a course made from one has its credits not recorded.
 */
@Component
class ProposalApplier {

    private final CourseService courses;
    private final ProgramService programs;
    private final PathwayService pathways;
    private final ProgramFactService facts;
    private final ObjectMapper json;

    ProposalApplier(CourseService courses, ProgramService programs, PathwayService pathways, ProgramFactService facts, ObjectMapper json) {
        this.courses = courses;
        this.programs = programs;
        this.pathways = pathways;
        this.facts = facts;
        this.json = json;
    }

    List<Applied> apply(Proposal proposal, CreditUnit unit) {
        return switch (proposal.kind()) {
            case PROGRAM_TOTAL_CREDITS -> fact(proposal, NumericField.TOTAL_CREDITS, payload(proposal, TotalCredits.class).credits());
            case PRACTICUM_HOURS -> fact(proposal, NumericField.PRACTICUM_HOURS, payload(proposal, Hours.class).hours());
            case INTERNSHIP_HOURS -> fact(proposal, NumericField.INTERNSHIP_HOURS, payload(proposal, Hours.class).hours());
            case REQUIRED_COURSE -> requiredCourse(proposal, payload(proposal, RequiredCourse.class), unit);
            case CHOICE_GROUP -> choiceGroup(proposal, payload(proposal, ChoiceGroup.class), unit);
            case COURSE_DESCRIPTION -> List.of();
        };
    }

    private <T extends ProposalPayload> T payload(Proposal proposal, Class<T> type) {
        return json.treeToValue(proposal.payload(), type);
    }

    private List<Applied> fact(Proposal proposal, NumericField key, BigDecimal value) {
        String name = key.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        Optional<ProgramFact> current = facts.list(proposal.programId()).stream().filter(f -> f.key() == key && f.current()).findFirst();
        if (current.isPresent()) {
            if (current.get().value().compareTo(value) == 0) {
                return List.of(new Applied(EntityKind.PROGRAM_FACT, current.get().id(), Effect.MATCHED));
            }
            throw new ConflictException("The program already records " + name + " as " + plain(current.get().value())
                    + "; this page says " + plain(value) + ". Nothing was changed. A person can record the new value as a new fact.");
        }
        ProgramFact created = facts.create(proposal.programId(), new CreateProgramFactRequest(key, value, proposal.documentId(),
                proposal.pageNumber(), proposal.quote()));
        return List.of(new Applied(EntityKind.PROGRAM_FACT, created.id(), Effect.CREATED));
    }

    private List<Applied> requiredCourse(Proposal proposal, RequiredCourse stated, CreditUnit unit) {
        Course existing = coursesByCode(proposal.programId()).get(codeKey(stated.code()));
        if (existing != null) {
            requireSameCredits(existing, stated.credits());
            return List.of(new Applied(EntityKind.COURSE, existing.id(), Effect.MATCHED));
        }
        Course created = courses.create(proposal.programId(), new CreateCourseRequest(stated.code(), stated.title(), true,
                singleCredits(stated.credits()), unit));
        return List.of(new Applied(EntityKind.COURSE, created.id(), Effect.CREATED));
    }

    private List<Applied> choiceGroup(Proposal proposal, ChoiceGroup stated, CreditUnit unit) {
        Program program = programs.get(proposal.programId());
        Map<String, Course> existing = coursesByCode(program.id());
        for (Member member : stated.members()) {
            Course course = existing.get(codeKey(member.code()));
            if (course != null && member.credits() != null) {
                requireSameCredits(course, member.credits());
            }
        }
        requireNewMembers(program, stated, existing);
        List<Applied> applied = new ArrayList<>();
        List<UUID> memberIds = new ArrayList<>();
        for (Member member : stated.members()) {
            Course course = existing.get(codeKey(member.code()));
            if (course != null) {
                memberIds.add(course.id());
                applied.add(new Applied(EntityKind.COURSE, course.id(), Effect.MATCHED));
            } else {
                Course created = courses.create(program.id(), program.catalogYear(), new CreateCourseRequest(member.code(), member.title(),
                        false, singleCredits(member.credits()), unit), GroupPlacement.NONE);
                memberIds.add(created.id());
                applied.add(new Applied(EntityKind.COURSE, created.id(), Effect.CREATED));
            }
        }
        UUID groupId = pathways.add(program.id(), new CreatePathwayGroupRequest(program.catalogYear(), stated.label(), stated.rule(),
                stated.minCount(), stated.minCredits(), memberIds, new CreatePathwayGroupRequest.Citation(proposal.documentId(), proposal.pageNumber(), proposal.quote())));
        applied.add(new Applied(EntityKind.PATHWAY_GROUP, groupId, Effect.CREATED));
        return applied;
    }

    /** A group that holds exactly these courses is already in force: a second one would ask the same of a graduate twice. */
    private void requireNewMembers(Program program, ChoiceGroup stated, Map<String, Course> existing) {
        Set<UUID> ids = new HashSet<>();
        for (Member member : stated.members()) {
            Course course = existing.get(codeKey(member.code()));
            if (course == null) {
                return;
            }
            ids.add(course.id());
        }
        for (PathwayView.Group group : pathways.read(program.id(), program.catalogYear()).groups()) {
            if (group.members().stream().map(PathwayView.Member::courseId).collect(Collectors.toSet()).equals(ids)) {
                throw new ConflictException("The graduation group \"" + group.label() + "\" already holds exactly these courses. Nothing was changed.");
            }
        }
    }

    /** The credits of the course now in force are the page's, or one of the page's range; otherwise the page and the program disagree. */
    private static void requireSameCredits(Course course, Quantity stated) {
        BigDecimal recorded = course.versions().get(course.versions().size() - 1).credits();
        boolean same = recorded != null && (stated.isRange() ? stated.admits(recorded) : stated.isExactly(recorded));
        if (!same) {
            throw new ConflictException(course.code() + " is already in the program with " + (recorded == null ? "credits not recorded"
                    : plain(recorded) + " credits") + "; this page says " + stated + ". Nothing was changed. A person can add a new version of the course.");
        }
    }

    /** 5.00 credits are 5 credits. */
    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    /** A range is not narrowed to a number: the course is made with its credits not recorded. */
    private static BigDecimal singleCredits(Quantity stated) {
        return stated == null || stated.isRange() ? null : stated.min();
    }

    private Map<String, Course> coursesByCode(UUID programId) {
        Map<String, Course> byCode = new LinkedHashMap<>();
        courses.list(programId).forEach(course -> byCode.put(codeKey(course.code()), course));
        return byCode;
    }

    /** "COUN 605", "coun605" and "COUN  605" are one course. */
    private static String codeKey(String code) {
        return code.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }
}
