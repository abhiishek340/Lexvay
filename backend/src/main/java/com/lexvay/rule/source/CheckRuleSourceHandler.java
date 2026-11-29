package com.lexvay.rule.source;

import com.lexvay.audit.AuditService;
import com.lexvay.common.TenantContext;
import com.lexvay.document.DocumentPage;
import com.lexvay.document.DocumentRepository;
import com.lexvay.document.DocumentService;
import com.lexvay.document.DuplicateDocumentException;
import com.lexvay.document.EmptyDocumentException;
import com.lexvay.document.ExtractedPage;
import com.lexvay.document.FileType;
import com.lexvay.document.QuoteVerifier;
import com.lexvay.document.TextExtractor;
import com.lexvay.document.TooManyScannedPagesException;
import com.lexvay.document.UnparsableDocumentException;
import com.lexvay.job.Job;
import com.lexvay.job.JobDeferred;
import com.lexvay.job.JobHandler;
import com.lexvay.job.JobRepository;
import com.lexvay.job.JobResult;
import com.lexvay.job.JobType;
import com.lexvay.job.PermanentJobFailure;
import com.lexvay.rule.LegalPosition;
import com.lexvay.rule.RuleVersion;
import com.lexvay.rule.RuleVersionRepository;
import com.lexvay.rule.RuleVersionService;
import com.lexvay.rule.source.profile.DateHint;
import com.lexvay.rule.source.profile.Profiled;
import com.lexvay.rule.source.profile.SourceProfile;
import com.lexvay.rule.source.profile.SourceProfiles;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Fetches one rule source and records what it found (F12, D-184). The fetch is polite (RG-2): the host's robots.txt and
 * request interval are asked first ({@link HostAdmission}; a source that must wait defers its job), and the request is
 * conditional when the source has validators. What comes back is validated before anything is made of it
 * ({@link ContentValidator}); a text that is not the rule text is recorded as SUSPECT_CONTENT and moves nothing.
 * Then the source's profile separates the operative text from the page's furniture (RG-3, D-577): the baseline is the
 * hash of the operative text, so a changed navigation bar or footer is not a change. A source whose baseline was made
 * by another profile (every source monitored before profiles existed, when its address now has one) is re-baselined,
 * once, without a draft.
 * A changed text becomes a stored document and an UNAPPROVED draft rule version made through
 * {@link RuleVersionService}, so extraction and the change event follow the path an upload takes; this class never
 * approves, edits or replaces anything. The draft says when the text was observed and nothing else: its legal status
 * is UNKNOWN and it has no effective date, because a crawler seeing a text says nothing about when the law takes
 * effect (D-551). The dates the text states are kept beside the observation as proposals, each with its verified
 * quote, for a person to accept (D-578). A change seen while a draft already waits is stored as well, as a
 * CHANGED_QUEUED check linked to that draft, so no observation is lost; the baseline stays the drafted text, so once
 * that draft is approved the next check drafts the page as it then reads (D-555). A page that cannot be fetched or read
 * is a recorded check, not a failed job: the source is checked again after a short, growing delay (D-381). A source
 * whose access is RESTRICTED or BLOCKED is never fetched, whoever asks (D-568), and nothing is fetched when no
 * monitoring contact URL is configured (D-566): the job fails before any request is made.
 */
@Component
public class CheckRuleSourceHandler implements JobHandler {

    /** The payload key of a check that reads the file a shell named, instead of the source's own address. */
    private static final String FOLLOW_URL = "followUrl";

    /** How many identifiers the detail of a check lists; the rest are counted. */
    private static final int LISTED_IDENTIFIERS = 8;

    /** What a profile made of the page, with the hash of its operative text. */
    private record Reading(SourceProfile profile, Profiled profiled, String hash) {
    }

    private final RuleSourceRepository sources;
    private final SourceObservationHintRepository hints;
    private final RuleVersionRepository ruleVersions;
    private final RuleVersionService ruleVersionService;
    private final DocumentService documents;
    private final DocumentRepository storedDocuments;
    private final TextExtractor extractor;
    private final SourceProfiles profiles;
    private final HttpFetcher fetcher;
    private final HostAdmission admission;
    private final MonitorSettings settings;
    private final AuditService audit;
    private final JobRepository jobs;

    /** A check of a shell: the file that holds the text is read by a job of its own, so the host's interval separates the two requests. */
    private static final class VersionNamed extends RuntimeException {
        private final SourceProfile.CurrentVersion version;

        VersionNamed(SourceProfile.CurrentVersion version) {
            super(null, null, false, false);
            this.version = version;
        }
    }

    public CheckRuleSourceHandler(RuleSourceRepository sources, SourceObservationHintRepository hints,
                                  RuleVersionRepository ruleVersions, RuleVersionService ruleVersionService,
                                  DocumentService documents, DocumentRepository storedDocuments, TextExtractor extractor,
                                  SourceProfiles profiles, HttpFetcher fetcher, HostAdmission admission,
                                  MonitorSettings settings, AuditService audit, JobRepository jobs) {
        this.sources = sources;
        this.hints = hints;
        this.ruleVersions = ruleVersions;
        this.ruleVersionService = ruleVersionService;
        this.documents = documents;
        this.storedDocuments = storedDocuments;
        this.extractor = extractor;
        this.profiles = profiles;
        this.fetcher = fetcher;
        this.admission = admission;
        this.settings = settings;
        this.audit = audit;
        this.jobs = jobs;
    }

    @Override
    public JobType type() {
        return JobType.CHECK_RULE_SOURCE;
    }

    @Override
    public Optional<JobResult> handle(Job job, Map<String, Object> payload) {
        if (!settings.hasContactUrl()) {
            throw new PermanentJobFailure(MonitorSettings.MISSING_CONTACT);
        }
        UUID sourceId = UUID.fromString(String.valueOf(payload.get("ruleSourceId")));
        RuleSource source = sources.findById(sourceId)
                .orElseThrow(() -> new PermanentJobFailure("Rule source " + sourceId + " not found"));
        AccessStatus access = source.governance().accessStatus();
        if (access.neverFetched()) {
            throw new PermanentJobFailure("Rule source " + sourceId + " has access status " + access + " and is never fetched");
        }
        OffsetDateTime observedAt = OffsetDateTime.now(ZoneOffset.UTC);
        Object followUrl = payload.get(FOLLOW_URL);
        URI target = URI.create(followUrl == null ? source.url() : String.valueOf(followUrl));
        CheckFinding finding;
        try {
            finding = check(source, target, followUrl != null, observedAt);
        } catch (VersionNamed named) {
            follow(job, source, named.version);
            return Optional.empty();
        }

        UUID tenantId = TenantContext.require();
        UUID checkId = sources.insertCheck(tenantId, sourceId, observedAt, access, finding);
        if (finding.dates() != null) {
            hints.insert(tenantId, checkId, finding.dates());
        }
        // Only a new draft, or a re-baseline, moves the baseline; a change kept behind a waiting draft is drafted once that one is decided.
        boolean movesBaseline = finding.baselineProfile() != null;
        sources.markChecked(sourceId, movesBaseline ? finding.contentHash() : source.lastContentHash(),
                movesBaseline ? finding.baselineProfile() : source.baselineProfile(),
                followUrl != null ? Validators.NONE : finding.validators() != null ? finding.validators() : source.validators(),
                finding.outcome());
        audit.recordAs(null, "RULE_SOURCE_CHECKED", "rule_source", sourceId, auditDetail(job, checkId, access, finding));
        return Optional.empty();
    }

    /**
     * The page the source's address is only a shell for names the file in force: a job of its own reads that file, from the
     * same host after the same interval, within the same allowed hosts and paths (RG-3c, D-806). Nothing is recorded as a
     * check of the shell, which says nothing about the law.
     */
    private void follow(Job job, RuleSource source, SourceProfile.CurrentVersion version) {
        UUID followUp = jobs.enqueue(JobType.CHECK_RULE_SOURCE, source.id(),
                Map.of("ruleSourceId", source.id().toString(), FOLLOW_URL, version.file().toString()));
        audit.recordAs(null, "RULE_SOURCE_VERSION_FOLLOWED", "rule_source", source.id(),
                Map.of("jobId", job.id().toString(), "followUpJobId", followUp.toString(), "version", version.label(),
                        "file", version.file().toString()));
    }

    private CheckFinding check(RuleSource source, URI url, boolean followed, OffsetDateTime observedAt) {
        switch (admission.admit(url)) {
            case HostAdmission.Wait wait -> throw new JobDeferred(wait.duration(), wait.reason());
            case HostAdmission.Disallowed disallowed -> {
                return CheckFinding.blockedByRobots(disallowed.reason());
            }
            case HostAdmission.Unavailable unavailable -> {
                return CheckFinding.failed(null, unavailable.reason());
            }
            case HostAdmission.Admitted admitted -> {
            }
        }
        HttpFetcher.Fetched fetched;
        try {
            fetched = fetcher.fetch(new HttpFetcher.FetchRequest(url, source.governance().scope(), followed ? Validators.NONE : source.validators()));
        } catch (FetchRejected e) {
            return CheckFinding.failed(null, e.getMessage());
        }
        return read(source, url, followed, fetched, observedAt);
    }

    /** What the server answered, from its status to the change it means, if any. */
    private CheckFinding read(RuleSource source, URI url, boolean followed, HttpFetcher.Fetched fetched, OffsetDateTime observedAt) {
        int status = fetched.status();
        if (status == 304 && source.lastContentHash() != null) {
            return CheckFinding.notModified(status);
        }
        if (status < 200 || status >= 300) {
            if ((status == 429 || status == 503) && fetched.retryAfter() != null) {
                admission.hold(URI.create(source.url()), fetched.retryAfter());
            }
            return CheckFinding.failed(status, "The server answered HTTP " + status);
        }
        FileType type;
        try {
            type = FileType.detectFetched(fetched.contentType(), fetched.body());
        } catch (IllegalArgumentException e) {
            return CheckFinding.suspect(status, e.getMessage());
        }
        if (!followed && type == FileType.HTML) {
            profiles.select(url).currentVersion(url, new String(fetched.body(), StandardCharsets.UTF_8)).ifPresent(named -> {
                throw new VersionNamed(named);
            });
        }
        List<ExtractedPage> pages;
        try {
            pages = extractor.extract(type, fetched.body());
        } catch (IllegalArgumentException | UnparsableDocumentException | EmptyDocumentException | TooManyScannedPagesException e) {
            return CheckFinding.failed(status, e.getMessage());
        }
        Optional<String> suspicion = ContentValidator.suspicion(source, type, fetched.body(), ContentHash.text(pages));
        if (suspicion.isPresent()) {
            return CheckFinding.suspect(status, suspicion.get());
        }
        SourceProfile profile = profiles.select(url);
        Profiled profiled = profile.profile(url, pages, observedAt.toLocalDate());
        Optional<String> notOperative = ContentValidator.operativeSuspicion(source, profiled.operativeText());
        if (notOperative.isPresent()) {
            return CheckFinding.suspect(status, notOperative.get());
        }
        Reading reading = new Reading(profile, profiled, ContentHash.of(QuoteVerifier.normalizeWhitespace(profiled.operativeText())));
        return compare(source, fetched, type, pages, reading, observedAt);
    }

    /** The text is valid: it is the baseline, or a change that is drafted or kept behind the draft that waits. */
    private CheckFinding compare(RuleSource source, HttpFetcher.Fetched fetched, FileType type, List<ExtractedPage> pages,
                                 Reading reading, OffsetDateTime observedAt) {
        int status = fetched.status();
        String hash = reading.hash();
        String profileName = reading.profile().name();
        if (source.lastContentHash() != null && !profileName.equals(source.baselineProfile())) {
            // The baseline is the hash of a text this profile did not make; the page is read afresh and no draft is made for the difference.
            return new CheckFinding(CheckOutcome.UNCHANGED, status, hash, "re-baselined (RG-3)", null, null, fetched.validators(),
                    profileName, null);
        }
        if (hash.equals(source.lastContentHash())) {
            return new CheckFinding(CheckOutcome.UNCHANGED, status, hash, null, null, null, fetched.validators(), null, null);
        }

        Optional<RuleVersion> current = ruleVersions.findCurrentApproved(source.jurisdictionId(), source.licenseType());
        UUID supersedesId = current.map(RuleVersion::id).orElse(null);
        Optional<RuleVersion> draft = ruleVersions.findDraft(source.jurisdictionId(), source.licenseType(), supersedesId);

        if (draft.isPresent() && sources.latestQueuedHash(source.id(), draft.get().id()).filter(hash::equals).isPresent()) {
            return new CheckFinding(CheckOutcome.UNCHANGED, status, hash,
                    "The text is the one already kept behind the waiting draft", null, null, null, null, null);
        }
        String label = source.label() + ", observed " + observedAt.toLocalDate();
        UUID documentId = store(fetched.body(), RuleVersionService.slug(label) + "." + type.extension(), pages);
        ObservedDates dates = verifiedDates(documentId, reading.profiled());
        String note = describe(reading.profiled());
        if (draft.isPresent()) {
            return new CheckFinding(CheckOutcome.CHANGED_QUEUED, status, hash,
                    "Kept behind draft rule version \"" + draft.get().label() + "\" (" + draft.get().id() + "), which is waiting for review"
                            + note, documentId, draft.get().id(), null, null, dates);
        }
        UUID ruleVersionId = ruleVersionService.createFromDocument(new RuleVersionService.NewVersion(
                source.jurisdictionCode(), source.licenseType(), label, source.url(), LegalPosition.unknown(), observedAt,
                supersedesId), documentId).ruleVersionId();
        return new CheckFinding(CheckOutcome.CHANGED, status, hash,
                "Draft rule version \"" + label + "\" created; it is not approved" + note, documentId, ruleVersionId,
                fetched.validators(), profileName, dates);
    }

    /** Content this tenant already holds, for example a page that went back to an earlier text, is reused. */
    private UUID store(byte[] bytes, String filename, List<ExtractedPage> pages) {
        try {
            return documents.storeRuleText(bytes, filename, pages);
        } catch (DuplicateDocumentException existing) {
            return existing.existingDocumentId();
        }
    }

    /** The dates the profile read, each kept only if its quote is in the text as stored (product rule 2); null when none is. */
    private ObservedDates verifiedDates(UUID documentId, Profiled profiled) {
        if (profiled.hints().isEmpty()) {
            return null;
        }
        String stored = storedDocuments.pages(documentId).stream().map(DocumentPage::text).collect(Collectors.joining("\n"));
        List<DateHint> verified = ObservationHints.verified(stored, profiled.hints());
        return verified.isEmpty() ? null : new ObservedDates(profiled.versionKey(), profiled.suggestedStatus(), verified);
    }

    /** What the profile found, for the detail of a check: the source's own version label and the identifiers. */
    private static String describe(Profiled profiled) {
        StringBuilder note = new StringBuilder();
        if (profiled.versionKey() != null) {
            note.append(" Source version label: ").append(profiled.versionKey()).append('.');
        }
        List<String> identifiers = profiled.identifiers();
        if (!identifiers.isEmpty()) {
            note.append(" Identifiers: ").append(String.join(", ", identifiers.subList(0, Math.min(LISTED_IDENTIFIERS, identifiers.size()))));
            if (identifiers.size() > LISTED_IDENTIFIERS) {
                note.append(" and ").append(identifiers.size() - LISTED_IDENTIFIERS).append(" more");
            }
            note.append('.');
        }
        return note.toString();
    }

    private static Map<String, Object> auditDetail(Job job, UUID checkId, AccessStatus access, CheckFinding finding) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("jobId", job.id().toString());
        detail.put("checkId", checkId.toString());
        detail.put("outcome", finding.outcome().name());
        detail.put("accessStatus", access.name());
        if (finding.httpStatus() != null) {
            detail.put("httpStatus", finding.httpStatus());
        }
        if (finding.documentId() != null) {
            detail.put("documentId", finding.documentId().toString());
            detail.put("ruleVersionId", finding.ruleVersionId().toString());
        }
        return detail;
    }
}
