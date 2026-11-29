export type Role = 'CONTRIBUTOR' | 'REVIEWER' | 'SIGNER' | 'ADMIN';
export type Finding = 'EVIDENCE_FOUND' | 'EVIDENCE_MISSING' | 'AMBIGUOUS';
export type DecisionKind = 'ACCEPTED' | 'EVIDENCE_REQUESTED' | 'GAP_CONFIRMED';
export type Outcome = 'MEETS' | 'DOES_NOT_MEET' | 'NOT_DETERMINED';
/** Where a page's stored text came from (F11); OCR pages carry a confidence from 0 to 100. */
export type TextSource = 'TEXT_LAYER' | 'OCR';

export interface UserView { id: string; tenantId: string; email: string; displayName: string; role: Role; }
/** GET /users: the people of the caller's tenant, for resolving ids to names. */
export interface UserSummary { id: string; displayName: string; role: Role; email: string; }
/** GET /users as an administrator sees it (F5a): the account's state as well. */
export interface Account extends UserSummary { active: boolean; createdAt: string; passwordSet: boolean; }
/** POST /users and POST /users/{id}/setup-code: the only copy of the code, valid until expiresAt (D-372). */
export interface UserSetup { user: Account; setupCode: string; expiresAt: string; }
export interface NewUser { email: string; displayName: string; role: Role; }
export interface SessionView { authenticated: boolean; user: UserView | null; csrfHeaderName: string | null; tenantName: string | null; demo: boolean; }

/** AC-2b: an academic export withdrew the record. Nothing is deleted; new assessments leave it out. */
export interface Withdrawal { exportId: string; at: string; }
/**
 * AC-2c: the academic source an export brought the record in from, and the export. `exportId` is null for a record
 * created before the reference named its export: its origin is the source alone. Null on a record a person created.
 */
export interface Origin { sourceId: string; sourceLabel: string; exportId: string | null; }
/** `withdrawn`: the program can no longer be assessed (a new assessment is refused); its past ones stay as they are. */
export interface Program { id: string; name: string; licenseType: string; catalogYear: string; jurisdictions: string[]; createdAt: string; withdrawn: Withdrawal | null; origin: Origin | null; }
/** POST /programs. Name, license type and catalog year are fixed once the program exists; target states can be added (AC-2b). */
export interface NewProgram { name: string; licenseType: string; catalogYear: string; jurisdictions: string[]; }
/** One catalog-year version of a course; the current one is the version no other version supersedes. */
export type CreditUnit = 'SEMESTER' | 'QUARTER';
/** `credits` is null when nobody recorded them; a new value is a new version. */
export interface CourseVersion {
  id: string; courseId: string; programId: string; catalogYear: string; required: boolean; credits: number | null; creditUnit: CreditUnit; supersedesId: string | null;
}
/** GET /programs/{id}/courses: a course with its versions, oldest first. */
export interface Course { id: string; programId: string; code: string; title: string; versions: CourseVersion[]; withdrawn: Withdrawal | null; origin: Origin | null; }
/** POST /programs/{id}/courses creates the course and its first version for the program's catalog year (D-039). */
export interface NewCourse { code: string; title: string; required: boolean; credits?: number; creditUnit?: CreditUnit; }
export interface NewCourseVersion { catalogYear: string; required: boolean; credits?: number; creditUnit?: CreditUnit; supersedesId: string | null; }

/** AC-1: how a group asks for its courses. */
export type PathwayKind = 'ALL_OF' | 'CHOOSE_COUNT' | 'CHOOSE_CREDITS';
/**
 * `onEveryPath` and `onSomePath` say whether the course alone is on every valid graduation path, and on some valid path.
 * `withdrawn` is set when an academic export withdrew the course (AC-2c).
 */
export type PathwayAnswer = 'TRUE' | 'FALSE' | 'UNKNOWN';
export interface PathwayMember {
  courseId: string; code: string; title: string; credits: number | null; creditUnit: CreditUnit; onEveryPath: PathwayAnswer; onSomePath: PathwayAnswer;
  withdrawn: Withdrawal | null;
}
export interface PathwayGroup {
  id: string; label: string; kind: PathwayKind; minCount: number | null; minCredits: number | null;
  citation: { spanId: string; documentId: string; filename: string; pageNumber: number; quote: string } | null; members: PathwayMember[];
}
/** GET /programs/{id}/pathway. `minimumCredits` is null while `unknowns` says what is not recorded. */
export interface Pathway {
  programId: string; catalogYear: string; groups: PathwayGroup[]; minimumCredits: number | null; minimumCreditsUnit: CreditUnit | null; unknowns: string[];
}
/** GET /programs/{id}/facts: every recorded fact, newest first; `current` marks the newest per key (D-036). */
export interface ProgramFact {
  id: string; programId: string; key: NumericField; value: number; evidenceSpanId: string; documentId: string; filename: string;
  pageNumber: number; quote: string; createdAt: string; createdBy: string; current: boolean;
}
/** POST /programs/{id}/facts: the server verifies the quote against the stored page (product rule 2). */
export interface NewProgramFact { key: NumericField; value: number; documentId: string; pageNumber: number; quote: string; }
/** The newest privacy event of a document (PRIV-1): held when flagged or withdrawn; `reasons` are the screen's rule codes, never the matched text. */
export interface PrivacyState { kind: 'SCREEN_FLAGGED' | 'CONFIRMED_CLEAN' | 'WITHDRAWN'; reasons: string[]; }
export type DocumentKind = 'SYLLABUS' | 'DEGREE_PLAN' | 'HANDBOOK' | 'ACCREDITATION';
/** POST /programs/{id}/documents (202): the document is stored and read by an ingest job. */
export interface UploadResult { documentId: string; jobId: string; }
/** GET /documents/{id}: the document with its pages and the latest ingest job (null for a document stored with its pages). */
export interface DocumentView {
  id: string; programId: string | null; courseVersionId: string | null; filename: string; kind: string; createdAt: string;
  pages: { pageNumber: number }[]; ingest: { jobId: string; status: JobStatus; error: string | null } | null;
}
export interface Jurisdiction { id: string; code: string; name: string; }

export interface JurisdictionSummary { jurisdiction: string; total: number; evidenceFound: number; evidenceMissing: number; ambiguous: number; decided: number; }
export interface AssessmentView { id: string; programId: string; status: 'QUEUED' | 'RUNNING' | 'FINISHED' | 'FAILED'; startedAt: string | null; finishedAt: string | null; llmModel: string; promptVersion: string; assessmentAsOf: string; jurisdictions: JurisdictionSummary[]; createdAt: string; }

export type RequirementType = 'NUMERIC' | 'SUBJECT' | 'SUPERVISED_HOURS' | 'ACCREDITATION' | 'JURISDICTION_SPECIFIC';
export type NumericField = 'TOTAL_CREDITS' | 'PRACTICUM_HOURS' | 'INTERNSHIP_HOURS';
export type NumericOperator = '>=' | '<=' | '=' | '>' | '<';
/** What kind of condition a requirement is (LAW-3); only program education is assessed. */
export type RequirementScope = 'PROGRAM_EDUCATION' | 'APPLICANT_CONDITION' | 'POST_DEGREE' | 'OUTSIDE_EVIDENCE_SCOPE';
export interface RequirementView { id: string; ref: string; title: string; text: string; type: RequirementType; numericField: NumericField | null; numericOperator: NumericOperator | null; numericValue: number | null; searchTerms: string[];
  /** Both are set on every requirement of an approved list; null while a list nobody has approved lacks them (LAW-3). */
  scope: RequirementScope | null; scopeBasis: string | null; }
export interface Evidence { spanId: string; documentId: string; filename: string; kind: string; courseVersionId: string | null; courseCode: string | null; courseRequired: boolean | null; pageNumber: number; charStart: number; charEnd: number; quote: string; textSource: TextSource; ocrConfidence: number | null; }
export interface Decision { kind: DecisionKind; note: string | null; userId: string; userDisplayName: string | null; at: string; }
export interface Mapping { id: string; assessmentId: string; jurisdictionId: string; jurisdiction: string; ruleVersionId: string; requirement: RequirementView; finding: Finding; method: 'RULES_ENGINE' | 'MATCH'; rationale: string; stale: boolean; evidence: Evidence | null; decision: Decision | null;
  /** How many times a person answered an evidence request on this requirement (F4); stays after a decision. */
  responseCount: number; }
/** A requirement of the rule version that the determination does not assess, with its scope in words and the citation a person gave (LAW-3). */
export interface NotAssessedRequirement { jurisdiction: string; ref: string; title: string; text: string; scope: RequirementScope; scopeLabel: string; scopeBasis: string; }
export interface MappingsView { assessmentId: string; jurisdiction: string | null; mappings: Mapping[]; notAssessed: NotAssessedRequirement[]; }

export interface Determination { id: string; programId: string; jurisdiction: string; ruleVersionId: string; ruleVersionLabel: string; assessmentId: string; outcome: Outcome; signedBy: string; signedByName: string; signedAt: string; status: 'SIGNED' | 'REOPENED'; versionsHash: string; courseVersionIds: string[];
  /** Its newest READY evidence report, null until one has been generated (D-515). */
  latestReadyReportId: string | null; latestReadyReportAt: string | null; }
export type DeterminationStatus = Determination['status'];

/** GET /determinations/register: one signed determination exactly as signed (F8). */
export interface RegisterRow {
  determinationId: string; programId: string; programName: string; licenseType: string; catalogYear: string;
  jurisdictionCode: string; jurisdictionName: string; outcome: Outcome; status: DeterminationStatus;
  signedBy: string; signedByName: string; signedAt: string; ruleVersionId: string; ruleVersionLabel: string;
  ruleEffectiveFrom: string; versionsHash: string; assessmentId: string; courseVersionCount: number;
  /** Why the determination was reopened when the law it cites stopped being in force; null otherwise. The signed fields never change. */
  ruleNoLongerInForce: RuleNoLongerInForce | null;
}
/** The word for why a rule is out of force (a recorded legal status that is not final, or EXPIRED when its end date passed) and the date it applies from. */
export interface RuleNoLongerInForce { status: 'PROPOSED' | 'SUPERSEDED' | 'REPEALED' | 'WITHDRAWN' | 'UNKNOWN' | 'EXPIRED'; on: string; }
export interface RegisterFilter { programId: string | null; jurisdiction: string | null; outcome: Outcome | null; includeReopened: boolean; }

export type DisclosureReason = 'SIGNED_NO_DETERMINATION' | 'NO_CURRENT_SIGNATURE';
/** A target jurisdiction in one of the three lists; the determination fields are null without a current signature. */
export interface DisclosureEntry {
  jurisdictionCode: string; jurisdictionName: string; determinationId: string | null; signedBy: string | null;
  signedByName: string | null; signedAt: string | null; ruleVersionLabel: string | null; versionsHash: string | null;
  reason: DisclosureReason | null; reopenedDeterminationId: string | null; reopenedAt: string | null;
  /** Set when the latest signature was reopened because the law it cites stopped being in force. */
  ruleNoLongerInForce: RuleNoLongerInForce | null;
}
/** GET /programs/{id}/determination-lists: every target jurisdiction in exactly one list. */
export interface DeterminationLists {
  program: { id: string; name: string; licenseType: string; catalogYear: string };
  generatedAt: string;
  determinedToMeet: DisclosureEntry[];
  determinedNotToMeet: DisclosureEntry[];
  noDeterminationMade: DisclosureEntry[];
}

export interface ChangeEvent {
  id: string; kind: 'RULE_VERSION' | 'COURSE_VERSION' | 'PATHWAY' | 'WITHDRAWAL' | 'RULE_STATUS'; oldId: string; newId: string; status: 'OPEN' | 'HANDLED'; createdAt: string;
  jurisdiction: string | null; oldLabel: string | null; newLabel: string | null; newApproved: boolean;
  courseCode: string | null; oldCatalogYear: string | null; newCatalogYear: string | null; newVersionHasDocument: boolean;
  /** For a PATHWAY change: the program, the group's label, whether it was added, retired or replaced by a group with more courses (`addedCourses`: their codes). */
  programName: string | null; groupLabel: string | null; addedCourses: string | null; pathwayChange: 'ADDED' | 'RETIRED' | 'COURSE_ADDED' | null;
  /** For a WITHDRAWAL: the program's name is `programName`, `exportId` the export that withdrew, `withdrawnRecords` the course codes and file names its signed determinations cited. */
  exportId: string | null; withdrawnRecords: string | null;
  /** For a RULE_STATUS: the rule version's `jurisdiction` and label (`oldLabel` and `newLabel`), why it is out of force and the date that applies from. */
  ruleStatus: RuleNoLongerInForce['status'] | null; ruleStatusOn: string | null;
  reopenedDeterminationIds: string[];
}
export interface ReportStatusView { id: string; determinationId: string; status: 'QUEUED' | 'READY' | 'FAILED'; }
/** GET /packages/{id}: the evidence package of a signed determination, built by a job (F15); `error` only when it failed. */
export interface EvidencePackageView {
  id: string; determinationId: string; status: 'QUEUED' | 'READY' | 'FAILED'; sizeBytes: number | null; sha256: string | null;
  createdAt: string; error: string | null;
}
/** The report a checked file is exactly, and its determination as it stands now (POST /reports/check, F14). */
export interface ReportCheckMatch {
  reportId: string; generatedAt: string; determinationId: string; programId: string; programName: string; jurisdictionCode: string;
  ruleVersionLabel: string; outcome: Outcome; signedByName: string; signedAt: string; determinationStatus: 'SIGNED' | 'REOPENED';
  reopenedAt: string | null; versionsHash: string;
  /** Why the determination was reopened when the law it cites stopped being in force; null otherwise. */
  ruleNoLongerInForce: RuleNoLongerInForce | null;
}
export interface ReportCheck { match: boolean; sha256: string; matchDetails: ReportCheckMatch | null; }
/** What one reading of a catalog document stored, as its job reports it (JOB-1): proposals stored, and quotes not found on the page. */
export interface ProposeFactsResult { type: 'PROPOSE_ACADEMIC_FACTS'; proposed: number; dropped: number; }
/** A job's typed result: one member per job type that has one, told apart by `type`. */
export type JobResult = ProposeFactsResult;
/** GET /jobs/{id}. The result is null until the job is done, for a type without one, and for a failed job. */
export interface JobView { id: string; type: string; status: string; attempts: number; error: string | null; result: JobResult | null; createdAt: string; }
export interface AuditEntry { id: string; userId: string | null; action: string; entityType: string; entityId: string | null; detail: Record<string, unknown>; createdAt: string; }
/**
 * GET /audit/verify (SEC-3): a walk over the tenant's seals. `pending` entries are written but not sealed yet; when
 * `intact` is false the first broken seal is named; nothing sealed gives a null `lastSealedAt` and `headHash`.
 */
export interface AuditVerification {
  sealed: number; pending: number; intact: boolean; firstBrokenSeq: number | null; firstBrokenReason: string | null;
  lastSealedAt: string | null; headHash: string | null;
}
export type JobStatus = 'QUEUED' | 'RUNNING' | 'DONE' | 'FAILED';
/** Where a rule version stands in law; a person records it with the source of its dates, nothing derives it from a fetch. */
export type LegalStatus = 'PROPOSED' | 'FINAL_NOT_EFFECTIVE' | 'IN_FORCE' | 'SUPERSEDED' | 'REPEALED' | 'WITHDRAWN' | 'UNKNOWN';
/** A change a rule source showed while a draft waited for review; its text is stored, behind that draft. */
export interface QueuedObservation { checkId: string; observedAt: string; documentId: string; contentHash: string; }
/** The legal status and dates are the current ones; `effectiveFrom` is null until a person records it. `observedAt` is when a monitored text was acquired (null for an upload). */
export interface RuleVersionView {
  id: string; jurisdiction: string; licenseType: string; label: string; sourceUrl: string;
  legalStatus: LegalStatus; effectiveFrom: string | null; effectiveTo: string | null; publishedAt: string | null; adoptedAt: string | null;
  datesBasis: string | null; observedAt: string | null; queuedObservations: QueuedObservation[];
  supersedesId: string | null; documentId: string; approval: { by: string; at: string } | null; requirementCount: number;
  extraction: { jobId: string; status: JobStatus; error: string | null } | null; createdAt: string;
}
/** POST /rule-versions; the server stores the text as the version's document and queues extraction. */
export interface NewRuleVersion {
  jurisdiction: string; licenseType: string; label: string; sourceUrl: string; legalStatus: LegalStatus; effectiveFrom: string; datesBasis: string;
  supersedesId: string | null; text: string;
}
/** POST /rule-versions/{id}/status: the whole legal position, appended as a new status row; a date needs its basis. */
export interface RuleStatusBody {
  legalStatus: LegalStatus; effectiveFrom: string | null; effectiveTo: string | null; publishedAt: string | null; adoptedAt: string | null;
  datesBasis: string | null;
}
export interface RequirementsView { ruleVersionId: string; approved: boolean; requirements: RequirementView[]; }
/**
 * One requirement in the PUT /rule-versions/{id}/requirements body (the model output schema, snake case). The
 * type is null while a reviewer has not chosen one; the server rejects that row with a message naming it.
 */
export interface RequirementDraft {
  ref: string; title: string; text: string; type: RequirementType | null;
  numeric_field: NumericField | null; numeric_operator: NumericOperator | null; numeric_value: number | null;
  /** The vocabulary a syllabus would use for the requirement (F7c), at most 12 terms; absent means none. */
  search_terms: string[];
  /** The scope a person sets, with the citation that places the requirement there; null while neither is set (LAW-3). */
  scope: RequirementScope | null; scope_basis: string | null;
}

export type DiffOp = 'EQUAL' | 'DELETE' | 'INSERT';
export interface DiffSegment { op: DiffOp; text: string; }
export type DiffStatus = 'ADDED' | 'REMOVED' | 'CHANGED' | 'UNCHANGED';
/**
 * SEARCH_TERMS: the terms changed; it never makes a requirement a different one for evaluation (D-254). SCOPE: whether the
 * requirement is assessed changed; SCOPE_BASIS: only the citation for the scope did (LAW-3).
 */
export type DiffAspect = 'TITLE' | 'TEXT' | 'TYPE' | 'NUMERIC' | 'SEARCH_TERMS' | 'SCOPE' | 'SCOPE_BASIS';
export interface DiffRow { status: DiffStatus; refChanged: boolean; before: RequirementView | null; after: RequirementView | null; changes: DiffAspect[]; textDiff: DiffSegment[] | null; }
export interface RuleVersionDiff {
  from: { id: string; label: string; effectiveFrom: string | null }; to: { id: string; label: string; effectiveFrom: string | null };
  summary: { added: number; removed: number; changed: number; unchanged: number }; requirements: DiffRow[]; ruleTextDiff: DiffSegment[];
}
/**
 * Which rule a target state is assessed against today: the one in force, or the words "No rule in force on <date>"; an
 * upcoming one is named too. `sourceNotice` is "Source stale" while a rule source of the state is not HEALTHY (RG-2).
 */
export interface RuleStanding {
  jurisdiction: string; inForce: RuleRef | null; upcoming: RuleRef | null; noRuleInForce: string | null; upcomingNotice: string | null;
  sourceNotice: string | null;
}
export interface RuleRef { id: string; label: string; effectiveFrom: string; }
export interface ProgramOverview { program: Program; assessment: AssessmentView | null; determinations: Determination[]; openChangeEvents: ChangeEvent[]; undecidedTotal: number; rules: RuleStanding[]; }
/** What one check of a rule source found (CheckOutcome.java). DRAFT_EXISTS was recorded before V025 and is no longer written. */
export type CheckOutcome = 'UNCHANGED' | 'NOT_MODIFIED' | 'CHANGED' | 'CHANGED_QUEUED' | 'DRAFT_EXISTS' | 'BLOCKED_BY_ROBOTS' | 'SUSPECT_CONTENT' | 'FETCH_FAILED';
/** How well the monitor keeps an eye on a source, computed when read; it says nothing about the law (SourceHealth.java). */
export type SourceHealth = 'HEALTHY' | 'STALE' | 'FAILING' | 'BLOCKED' | 'SUSPECT' | 'UNREVIEWED';
/** Whether a person permitted fetching the source; only PERMITTED ones are fetched on a schedule. */
export type AccessStatus = 'UNREVIEWED' | 'PERMITTED' | 'RESTRICTED' | 'BLOCKED';
export type AuthorityClass = 'STATUTE' | 'ADMIN_RULE' | 'REGISTER' | 'BOARD_GUIDANCE' | 'BOARD_FORM' | 'OTHER';
/** How a source is governed (RG-2); PUT /rule-sources/{id}/governance takes the same shape and replaces it whole. */
export interface SourceGovernance {
  authorityClass: AuthorityClass; allowedHosts: string[]; allowedPathPrefixes: string[]; expectedIdentifiers: string[];
  accessStatus: AccessStatus; accessNote: string | null; ownerUserId: string | null;
}
/** GET /rule-sources: one source with its schedule, governance, health and latest check (null before the first one). */
export interface RuleSourceView {
  id: string; jurisdiction: string; licenseType: string; label: string; url: string; checkIntervalHours: number; active: boolean;
  lastCheckedAt: string | null; lastSuccessAt: string | null; nextCheckAt: string | null; consecutiveFailures: number; createdAt: string;
  governance: SourceGovernance; health: SourceHealth;
  latestCheck: { checkedAt: string; outcome: CheckOutcome; httpStatus: number | null; detail: string | null; documentId: string | null; ruleVersionId: string | null } | null;
}
/** GET /rule-sources/{id}/checks: one recorded check, newest first; only a changed check carries a document and a rule version. */
export interface RuleSourceCheck {
  id: string; checkedAt: string; outcome: CheckOutcome; accessStatus: AccessStatus; httpStatus: number | null; contentHash: string | null;
  detail: string | null; documentId: string | null; ruleVersionId: string | null;
}
/** POST /rule-sources: registers the source (its own host, class Other, access not reviewed) and queues its first check. */
export interface NewRuleSource { jurisdictionCode: string; licenseType: string; label: string; url: string; checkIntervalHours: number; }

/** AC-2: where an institution leaves its export, a folder under the server's drop root or a read-only SFTP account. */
export type AcademicSourceKind = 'DROP_FOLDER' | 'SFTP';
/** How well exports arrive, computed by the server when a source is read (AcademicSourceHealth.java, AC-2c). It says nothing about the programs. */
export type AcademicSourceHealth = 'NOT_SYNCED' | 'CURRENT' | 'STALE' | 'FAILING';
/**
 * GET /academic-sources: one export source. The connection holds nothing secret: an SFTP source names the server's
 * environment variable that points at its key file. `programScope` is null when every program of the export is accepted;
 * the checkpoint is the last export applied completely, null before the first.
 */
export interface AcademicSourceView {
  id: string; label: string; kind: AcademicSourceKind; programScope: string[] | null; scheduleMinutes: number; active: boolean;
  connection: {
    dropPath: string | null; host: string | null; port: number | null; user: string | null; remoteDirectory: string | null;
    hostKeyFingerprint: string | null; privateKeyEnv: string | null;
  };
  health: {
    lastAttemptAt: string | null; lastSuccessAt: string | null; lastError: string | null; consecutiveFailures: number; status: AcademicSourceHealth;
  };
  checkpoint: { exportId: string; generatedAt: string } | null;
  nextSyncAt: string | null; createdAt: string;
}
/** SyncReport.counts: what one applied export created, left unchanged and withdrew. */
export interface AcademicSyncCounts {
  programsCreated: number; programsUnchanged: number; coursesCreated: number; courseVersionsAdded: number; coursesUnchanged: number;
  groupsCreated: number; groupsReplaced: number; groupsUnchanged: number; documentsStored: number; documentsAlreadyHeld: number;
  documentsUnchanged: number; withdrawn: number; outOfScope: number; notInLastFull: number; warnings: number;
}
/**
 * GET /academic-sources/{id}/syncs, newest first: a sync that applied an export (COMPLETED, with its report) or gave up
 * on it (FAILED, with the reason and an empty report). The manifest's facts are null when it could not be read.
 */
export interface AcademicSync {
  id: string; jobId: string; status: 'COMPLETED' | 'FAILED'; exportId: string | null; mode: 'FULL' | 'DELTA' | null; generatedAt: string | null;
  startedAt: string | null; finishedAt: string; error: string | null; report: { counts?: AcademicSyncCounts; warnings?: string[] };
}
/** POST /academic-sources. The fields of the other kind are left out; a private key never is part of it, only its variable's name. */
export interface NewAcademicSource {
  label: string; kind: AcademicSourceKind; scheduleMinutes: number; dropPath?: string; host?: string; port?: number; user?: string;
  remoteDirectory?: string; hostKeyFingerprint?: string; privateKeyEnv?: string;
}
/** GET /documents/{id}/pages/{n}: one immutable page of extracted text. */
export interface DocumentPage { documentId: string; filename: string; kind: string; courseCode: string | null; courseRequired: boolean | null; pageNumber: number; pageCount: number; text: string; textSource: TextSource; ocrConfidence: number | null; }

/** GET /programs/{id}/documents: the program's documents with their course context; `current` is false for an earlier catalog year. */
export interface ProgramDocument {
  id: string; filename: string; kind: string; courseVersionId: string | null; courseCode: string | null; courseTitle: string | null;
  catalogYear: string | null; courseRequired: boolean | null; pageCount: number; current: boolean; createdAt: string; withdrawn: Withdrawal | null; origin: Origin | null;
  privacy: PrivacyState | null;
}

/** AC-3: what a fact a catalog page appears to state is about. */
export type ProposalKind = 'PROGRAM_TOTAL_CREDITS' | 'REQUIRED_COURSE' | 'CHOICE_GROUP' | 'PRACTICUM_HOURS' | 'INTERNSHIP_HOURS' | 'COURSE_DESCRIPTION';
/** An amount as the page states it: a single number has `min` equal to `max`; a range stays a range (rule 3). */
export interface Quantity { min: number; max: number; }
/** A member of a proposed group; `credits` is null when the page lists the course without them. */
export interface ProposedMember { code: string; title: string; credits: Quantity | null; }
/** The payload of each kind as the server stores it (ProposalPayload.java). Every number is one the page states. */
export interface TotalCreditsPayload { credits: number; }
export interface RequiredCoursePayload { code: string; title: string; credits: Quantity; }
export interface ChoiceGroupPayload {
  label: string; rule: 'CHOOSE_COUNT' | 'CHOOSE_CREDITS'; minCount: number | null; minCredits: number | null; members: ProposedMember[];
}
export interface HoursPayload { hours: number; }
export interface CourseDescriptionPayload { code: string; text: string; }
/** What a decision made: a record it CREATED, or one that already said the same and was MATCHED (nothing written). */
export interface ProposalApplied { kind: 'COURSE' | 'PATHWAY_GROUP' | 'PROGRAM_FACT'; id: string; effect: 'CREATED' | 'MATCHED'; }
export interface ProposalDecision { outcome: 'ACCEPTED' | 'REJECTED'; reason: string | null; decidedBy: string; decidedByName: string | null; decidedAt: string; }
interface ProposalBase {
  id: string; programId: string; documentId: string; filename: string; pageNumber: number; quote: string; charStart: number; charEnd: number;
  parserVersion: string; createdAt: string; decision: ProposalDecision | null; applied: ProposalApplied[];
}
/**
 * GET /programs/{id}/proposals (AC-3): a fact a catalog page appears to state, with the quote the server verified on the
 * stored page (rule 2). Nothing is recorded until a person accepts it. The kind decides the payload.
 */
export type Proposal = ProposalBase & (
  | { kind: 'PROGRAM_TOTAL_CREDITS'; payload: TotalCreditsPayload }
  | { kind: 'REQUIRED_COURSE'; payload: RequiredCoursePayload }
  | { kind: 'CHOICE_GROUP'; payload: ChoiceGroupPayload }
  | { kind: 'PRACTICUM_HOURS' | 'INTERNSHIP_HOURS'; payload: HoursPayload }
  | { kind: 'COURSE_DESCRIPTION'; payload: CourseDescriptionPayload }
);
/** POST /proposals/{id}/decision. A rejection needs a reason (at most 500 characters). */
export interface ProposalDecisionBody { decision: 'ACCEPTED' | 'REJECTED'; reason?: string; }
export type ManifestKind =
  | 'CATALOG_YEAR' | 'PROGRAM_TOTAL_CREDITS' | 'PRACTICUM_HOURS' | 'INTERNSHIP_HOURS' | 'SUPERVISION_POLICY' | 'COURSE_DESCRIPTION' | 'COURSE_CREDITS' | 'GROUP_MINIMUM';
export interface ManifestRequirement { jurisdiction: string; ref: string; title: string; }
/** A gap in evidence: its kind, the course or group it is about (null for the program), why, and the requirements it leaves without evidence. */
export interface ManifestEntry { kind: ManifestKind; subject: string | null; reason: string; requirements: ManifestRequirement[]; }
/**
 * GET /programs/{id}/evidence-manifest (AC-3, D-612): what the stored documents and accepted facts do not yet supply for the
 * approved rules in force of the target states. Gaps in evidence, never a verdict; computed on every read.
 */
export interface EvidenceManifest {
  programId: string; catalogYear: string; rules: { jurisdiction: string; label: string }[]; jurisdictionsWithoutRule: string[]; entries: ManifestEntry[];
}

/** OPEN: waiting for an answer. ANSWERED: answered and back with the reviewer. ALL is a filter only. */
export type EvidenceRequestStatus = 'OPEN' | 'ANSWERED';
export interface EvidenceResponseSummary { id: string; providedBy: string; providedByName: string; createdAt: string; filename: string; pageNumber: number; }
/** GET /programs/{id}/evidence-requests: one requirement for which a reviewer asked the program for evidence. */
export interface EvidenceRequest {
  mappingId: string; jurisdiction: string; requirementRef: string; requirementTitle: string; status: EvidenceRequestStatus; stale: boolean;
  /** FIX-3: the requirement's assessment and jurisdiction already have a signed determination, so the server refuses an answer. */
  signed: boolean;
  requestNote: string | null; requestedBy: string; requestedByName: string | null; requestedAt: string;
  responseCount: number; latestResponse: EvidenceResponseSummary | null;
}
/** GET /mappings/{id}/evidence-responses: a person's answer with the verified passage it cites (page-relative offsets). */
export interface EvidenceResponse {
  id: string; reviewEventId: string; documentId: string; filename: string; kind: string; courseCode: string | null; courseRequired: boolean | null;
  pageNumber: number; charStart: number; charEnd: number; quote: string; comment: string | null; providedBy: string; providedByName: string; createdAt: string;
}
/** POST /mappings/{id}/evidence-responses: the server verifies the quote against the stored page (product rule 2). */
export interface EvidenceResponseBody { documentId: string; pageNumber: number; quote: string; comment: string | null; }

/** GET /work-queue (F13): what needs the signed-in user. Program fields are null for jurisdiction-wide and tenant-wide kinds. */
export type WorkQueueKind = 'REQUIREMENTS_TO_REVIEW' | 'EVIDENCE_REQUESTS_OPEN' | 'RULE_VERSIONS_TO_APPROVE' | 'EXTRACTION_FAILED' | 'CHANGES_OPEN' | 'READY_TO_SIGN' | 'ASSESSMENTS_FAILED';
export interface WorkItem {
  kind: WorkQueueKind; programId: string | null; programName: string | null; jurisdictionCode: string | null; count: number; oldestAt: string;
  ids: { assessmentId?: string; mappingIds?: string[]; blockedCount?: number; ruleVersionIds?: string[]; changeKind?: string; changeEventIds?: string[]; programIds?: string[]; assessmentIds?: string[] };
}
export interface WorkQueue { generatedAt: string; counts: Partial<Record<WorkQueueKind, number>>; items: WorkItem[]; }

/** F10a: where the evidence of a requirement sits. SYSTEM is the mapping's own verified span, PERSON an evidence response. */
export type CoverageSource = 'SYSTEM' | 'PERSON';
/** Descriptive flags with fixed names (D-392); they say where the evidence sits and never judge it. */
export type CoverageRisk = 'NONE' | 'OUTDATED_EVIDENCE' | 'NO_EVIDENCE' | 'ELECTIVE_ONLY' | 'PATHS_UNKNOWN' | 'SINGLE_COURSE';
/** A current course version of the program: a column of the matrix. */
export interface CoverageCourse { courseId: string; courseVersionId: string; code: string; title: string; catalogYear: string; required: boolean; }
export interface CoverageCell { courseVersionId: string; source: CoverageSource; quoteCount: number; }
/** Evidence on a superseded course version; `supersededBy` is the current version, a column of `courses` (D-394). */
export interface CoverageOutdatedCell { courseVersionId: string; code: string; catalogYear: string; supersededBy: string; source: CoverageSource; quoteCount: number; }
export interface CoverageProgramDocument { documentId: string; filename: string; kind: string; source: CoverageSource; }
export interface CoverageRequirement {
  mappingId: string; ref: string; title: string; type: RequirementType; finding: Finding; decision: DecisionKind | null;
  cells: CoverageCell[]; outdatedCells: CoverageOutdatedCell[]; programLevel: CoverageProgramDocument[]; risk: CoverageRisk;
}
/** GET /programs/{id}/coverage?jurisdiction=XX. `assessmentId` and `ruleVersion` are null before the first finished assessment. */
export interface CoverageMatrix {
  program: { id: string; name: string }; jurisdiction: { code: string; name: string }; assessmentId: string | null;
  ruleVersion: { id: string; label: string } | null; courses: CoverageCourse[]; requirements: CoverageRequirement[];
}
