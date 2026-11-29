package com.lexvay.catalog;

import com.lexvay.catalog.EvidenceManifest.Entry;
import com.lexvay.catalog.EvidenceManifest.Kind;
import com.lexvay.catalog.EvidenceManifest.RequirementRef;
import com.lexvay.catalog.EvidenceManifest.RuleRef;
import com.lexvay.pathway.GroupKind;
import com.lexvay.pathway.PathwayService;
import com.lexvay.pathway.PathwayView;
import com.lexvay.program.Program;
import com.lexvay.program.ProgramFact;
import com.lexvay.program.ProgramFactRepository;
import com.lexvay.program.ProgramService;
import com.lexvay.rule.Jurisdiction;
import com.lexvay.rule.JurisdictionRepository;
import com.lexvay.rule.NumericField;
import com.lexvay.rule.Requirement;
import com.lexvay.rule.RequirementType;
import com.lexvay.rule.RuleVersion;
import com.lexvay.rule.RuleVersionRepository;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The missing-evidence manifest (AC-3, D-612): for each target state's approved rule in force, which of its requirements
 * the program's stored documents and accepted facts leave without evidence, and why. Only assessed requirements are
 * listed (LAW-3): a condition after the degree is not something a program's documents could supply. Everything is read in one
 * transaction and nothing is stored. An entry exists only when it blocks at least one requirement.
 */
@Service
public class EvidenceManifestService {

    private final ProgramService programs;
    private final JurisdictionRepository jurisdictions;
    private final RuleVersionRepository ruleVersions;
    private final ProgramFactRepository facts;
    private final PathwayService pathways;
    private final ManifestRepository stored;

    EvidenceManifestService(ProgramService programs, JurisdictionRepository jurisdictions, RuleVersionRepository ruleVersions,
                            ProgramFactRepository facts, PathwayService pathways, ManifestRepository stored) {
        this.programs = programs;
        this.jurisdictions = jurisdictions;
        this.ruleVersions = ruleVersions;
        this.facts = facts;
        this.pathways = pathways;
        this.stored = stored;
    }

    /** One requirement of an approved rule in force, with the state it belongs to. */
    private record Needed(String jurisdiction, Requirement requirement) {

        RequirementRef ref() {
            return new RequirementRef(jurisdiction, requirement.ref(), requirement.title());
        }
    }

    @Transactional(readOnly = true)
    public EvidenceManifest manifest(UUID programId) {
        Program program = programs.get(programId);
        List<Jurisdiction> targets = jurisdictions.findByCodes(program.jurisdictions());
        Map<UUID, RuleVersion> inForce = ruleVersions.findInForce(targets.stream().map(Jurisdiction::id).toList(), program.licenseType(),
                LocalDate.now(ZoneOffset.UTC));
        Map<UUID, List<Requirement>> requirements = ruleVersions.requirementsOf(inForce.values().stream().map(RuleVersion::id).toList());
        List<Needed> needed = new ArrayList<>();
        List<RuleRef> rules = new ArrayList<>();
        for (Jurisdiction target : targets) {
            RuleVersion version = inForce.get(target.id());
            if (version != null) {
                rules.add(new RuleRef(target.code(), version.label()));
                requirements.getOrDefault(version.id(), List.of()).stream().filter(Requirement::assessed)
                        .forEach(r -> needed.add(new Needed(target.code(), r)));
            }
        }
        Set<NumericField> recorded = facts.currentFacts(programId).stream().map(ProgramFact::key).collect(Collectors.toSet());
        ManifestRepository.Stored documents = stored.read(programId, program.catalogYear());
        PathwayView pathway = pathways.read(programId, program.catalogYear());

        List<Entry> entries = new ArrayList<>();
        add(entries, Kind.CATALOG_YEAR, null, "No stored document of this program contains the text " + program.catalogYear()
                + ", so what the documents describe is not tied to that catalog year", needed, n -> true, !documents.yearNamed());
        for (var fact : Map.of(Kind.PROGRAM_TOTAL_CREDITS, NumericField.TOTAL_CREDITS, Kind.PRACTICUM_HOURS, NumericField.PRACTICUM_HOURS,
                Kind.INTERNSHIP_HOURS, NumericField.INTERNSHIP_HOURS).entrySet()) {
            add(entries, fact.getKey(), null, "The program records no " + words(fact.getValue()) + ", from a document or from an accepted catalog fact",
                    needed, n -> n.requirement().numericField() == fact.getValue(), !recorded.contains(fact.getValue()));
        }
        add(entries, Kind.SUPERVISION_POLICY, null, "No stored handbook mentions supervision", needed,
                n -> n.requirement().type() == RequirementType.SUPERVISED_HOURS, !documents.supervisionMentioned());
        Predicate<Needed> subject = n -> n.requirement().type() == RequirementType.SUBJECT;
        Predicate<Needed> totalCredits = n -> n.requirement().numericField() == NumericField.TOTAL_CREDITS;
        for (PathwayView.Group group : pathway.groups()) {
            if (group.kind() != GroupKind.ALL_OF) {
                add(entries, Kind.GROUP_MINIMUM, group.label(), "The graduation group \"" + group.label() + "\" does not record how many courses or credits it asks for",
                        needed, totalCredits, group.minCount() == null && group.minCredits() == null);
                continue;
            }
            for (PathwayView.Member member : group.members()) {
                add(entries, Kind.COURSE_DESCRIPTION, member.code(), member.code() + " is required and has neither a syllabus nor an accepted catalog description",
                        needed, subject, !documents.coursesWithSyllabus().contains(member.courseId())
                                && !documents.describedCodes().contains(member.code().replaceAll("\\s+", "").toUpperCase(Locale.ROOT)));
                add(entries, Kind.COURSE_CREDITS, member.code(), "The credits of " + member.code() + " are not recorded", needed, totalCredits,
                        member.credits() == null);
            }
        }
        entries.sort(Comparator.comparing(Entry::kind).thenComparing(e -> e.subject() == null ? "" : e.subject()));
        return new EvidenceManifest(programId, program.catalogYear(), rules,
                targets.stream().map(Jurisdiction::code).filter(code -> rules.stream().noneMatch(r -> r.jurisdiction().equals(code))).toList(), entries);
    }

    /** Adds an entry when it applies and blocks at least one requirement of the rules read. */
    private static void add(List<Entry> entries, Kind kind, String subject, String reason, List<Needed> needed,
                            Predicate<Needed> blocks, boolean applies) {
        if (!applies) {
            return;
        }
        List<RequirementRef> blocked = needed.stream().filter(blocks).map(Needed::ref).toList();
        if (!blocked.isEmpty()) {
            entries.add(new Entry(kind, subject, reason, blocked));
        }
    }

    private static String words(NumericField field) {
        return field.name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }
}
