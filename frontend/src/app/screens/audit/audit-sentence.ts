import { DECISION_LABEL, LEGAL_STATUS_LABEL, NUMERIC_FIELD_LABEL, OUTCOME_LABEL, ROLE_LABEL, humanize } from '../../core/labels';
import { DecisionKind, LegalStatus, NumericField, Outcome, Role } from '../../core/models';

/** What a sentence is built from: who acted (a name, "System" or "Former user") and the entry's stored detail. */
export interface SentenceInput {
  actor: string;
  detail: Record<string, unknown>;
  /** "CA" becomes "California"; an unknown code stays as it is. */
  jurisdictionName: (code: string) => string;
}

type Sentence = (input: SentenceInput) => string;

/** A detail value as text when it is a non-empty string or a number; anything else (missing, an object) is null. */
function text(detail: Record<string, unknown>, key: string): string | null {
  const value = detail[key];
  if (typeof value === 'number' && Number.isFinite(value)) { return String(value); }
  return typeof value === 'string' && value.trim() !== '' ? value.trim() : null;
}

function number(detail: Record<string, unknown>, key: string): number | null {
  const value = detail[key];
  return typeof value === 'number' && Number.isFinite(value) ? value : null;
}

/** "1 requirement", "9 requirements"; null when the count is missing. */
function count(n: number | null, singular: string, plural = `${singular}s`): string | null {
  return n === null ? null : `${n} ${n === 1 ? singular : plural}`;
}

/** "a signer", "an administrator". */
function roleWithArticle(role: unknown): string {
  const label = (ROLE_LABEL[role as Role] ?? 'member').toLowerCase();
  return `${/^[aeiou]/.test(label) ? 'an' : 'a'} ${label}`;
}

const ref = (d: Record<string, unknown>): string => text(d, 'requirementRef') ?? 'a requirement';
const email = (d: Record<string, unknown>): string => text(d, 'email') ?? 'a user';
const withCount = (base: string, n: string | null): string => (n ? `${base} (${n})` : base);
const isRule = (d: Record<string, unknown>): boolean => !['COURSE_VERSION', 'PATHWAY', 'WITHDRAWAL', 'RULE_STATUS'].includes(String(d['kind']));
const isPathway = (d: Record<string, unknown>): boolean => d['kind'] === 'PATHWAY';
const isWithdrawal = (d: Record<string, unknown>): boolean => d['kind'] === 'WITHDRAWAL';
const isRuleStatus = (d: Record<string, unknown>): boolean => d['kind'] === 'RULE_STATUS';

const JOB_NOUN: Record<string, string> = {
  INGEST_DOCUMENT: 'reading a document',
  EXTRACT_REQUIREMENTS: 'extracting requirements',
  RUN_ASSESSMENT: 'an assessment',
  RERUN_CHANGE: 'a re-run',
  GENERATE_REPORT: 'an evidence report PDF',
  BUILD_PACKAGE: 'an evidence package',
  CHECK_RULE_SOURCE: 'a rule source check',
  SYNC_ACADEMIC_SOURCE: 'an academic export sync',
  PROPOSE_ACADEMIC_FACTS: 'reading a catalog document',
  CHECK_RULE_EXPIRY: 'a check for rules no longer in force',
};

const CHECK_RESULT: Record<string, string> = {
  UNCHANGED: 'no change',
  NOT_MODIFIED: 'the board\'s server said the page has not changed',
  CHANGED: 'new text, a draft rule version was created',
  CHANGED_QUEUED: 'new text, kept behind the draft that waits for review',
  DRAFT_EXISTS: 'new text, a draft already waited for review (not kept)',
  FETCH_FAILED: 'it could not be fetched',
  BLOCKED_BY_ROBOTS: 'the site\'s robots.txt does not allow it, so nothing was fetched',
  SUSPECT_CONTENT: 'what came back did not look like the rule text, so nothing was kept',
};

/** How a person reviewed a rule source's terms of use and robots.txt, as it reads in a sentence. */
const ACCESS_WORD: Record<string, string> = {
  UNREVIEWED: 'not reviewed',
  PERMITTED: 'permitted',
  RESTRICTED: 'restricted',
  BLOCKED: 'blocked',
};

/** The access status inside a governance snapshot (the "before" or "after" of an entry), or null. */
function accessOf(snapshot: unknown): string | null {
  return typeof snapshot === 'object' && snapshot !== null ? text(snapshot as Record<string, unknown>, 'accessStatus') : null;
}

/** What a proposed academic fact is, as it reads after "the proposed". */
const PROPOSAL_KIND: Record<string, string> = {
  PROGRAM_TOTAL_CREDITS: 'total credits',
  REQUIRED_COURSE: 'required course',
  CHOICE_GROUP: 'choice group',
  PRACTICUM_HOURS: 'practicum hours',
  INTERNSHIP_HOURS: 'internship hours',
  COURSE_DESCRIPTION: 'course description',
};

const REFUSAL_REASON: Record<string, string> = {
  NO_MODEL_FOR_REAL_DATA: 'no model is configured for real data',
  PAID_CALLS_NOT_APPROVED: 'paid model calls are not approved',
  COST_UNKNOWN: 'its cost is unknown',
  OVER_BUDGET: 'it would pass the monthly budget',
};

const MODE_WORD: Record<string, string> = { DEMO: 'demo', LIVE: 'real' };

/**
 * One sentence per audited action, starting with who acted: "Dana Whitfield accepted CA-3". Every action the backend
 * records has an entry (audit-sentence.spec.ts reads the backend's sources to prove it). A sentence never prints a raw
 * value it does not understand; a missing detail falls back to a general noun ("a requirement").
 */
export const AUDIT_SENTENCES: Record<string, Sentence> = {
  LOGIN_SUCCEEDED: ({ actor, detail }) => (detail['method'] === 'oidc' ? `${actor} signed in with single sign-on` : `${actor} signed in`),
  LOGOUT: ({ actor }) => `${actor} signed out`,
  PASSWORD_SET: ({ actor }) => `${actor} set a password`,
  PASSWORD_REHASHED: ({ actor }) => `${actor}'s password hash was upgraded at sign-in`,
  TENANT_CREATED: ({ actor, detail }) => `${actor} created the organization${text(detail, 'name') ? ` ${text(detail, 'name')}` : ''}`,
  USER_CREATED: ({ actor, detail }) => `${actor} added ${email(detail)} as ${roleWithArticle(detail['role'])}`,
  USER_SETUP_CODE_ISSUED: ({ actor, detail }) => `${actor} issued a setup code for ${email(detail)}`,
  USER_ROLE_CHANGED: ({ actor, detail }) => {
    const from = ROLE_LABEL[detail['from'] as Role];
    const to = ROLE_LABEL[detail['to'] as Role];
    return from && to ? `${actor} changed ${email(detail)} from ${from.toLowerCase()} to ${to.toLowerCase()}` : `${actor} changed the role of ${email(detail)}`;
  },
  USER_DEACTIVATED: ({ actor, detail }) => `${actor} withdrew access for ${email(detail)}`,
  USER_REACTIVATED: ({ actor, detail }) => `${actor} restored access for ${email(detail)}`,
  PROGRAM_CREATED: ({ actor, detail }) => `${actor} created the program${text(detail, 'name') ? ` ${text(detail, 'name')}` : ''}`,
  PROGRAM_JURISDICTION_ADDED: ({ actor, detail, jurisdictionName }) =>
    text(detail, 'jurisdiction') ? `${actor} added ${jurisdictionName(text(detail, 'jurisdiction')!)} as a target state of a program` : `${actor} added a target state of a program`,
  COURSE_CREATED: ({ actor, detail }) => `${actor} added the course${text(detail, 'code') ? ` ${text(detail, 'code')}` : ''}`,
  COURSE_VERSION_ADDED: ({ actor, detail }) =>
    text(detail, 'catalogYear') ? `${actor} added catalog year ${text(detail, 'catalogYear')} of a course` : `${actor} added a course version`,
  PATHWAY_GROUP_CREATED: ({ actor, detail }) => `${actor} added the graduation group${text(detail, 'label') ? ` ${text(detail, 'label')}` : ''}`,
  PATHWAY_GROUP_RETIRED: ({ actor, detail }) => `${actor} retired the graduation group${text(detail, 'label') ? ` ${text(detail, 'label')}` : ''}`,
  DOCUMENT_UPLOADED: ({ actor, detail }) => `${actor} uploaded ${text(detail, 'filename') ?? 'a document'}`,
  DOCUMENT_INGESTED: ({ actor, detail }) => {
    const pages = count(number(detail, 'pages'), 'page');
    const ocr = number(detail, 'ocrPages');
    const base = pages ? `${actor} extracted the text of ${pages}` : `${actor} extracted the text of a document`;
    return ocr ? `${base}, ${ocr} by OCR` : base;
  },
  DOCUMENT_PRIVACY_FLAGGED: ({ actor }) => `${actor} held a document for privacy review`,
  DOCUMENT_PRIVACY_CONFIRMED_CLEAN: ({ actor }) => `${actor} confirmed that a held document has no student data`,
  DOCUMENT_PRIVACY_WITHDRAWN: ({ actor }) => `${actor} withdrew a held document because it has student data`,
  PRIVACY_SETTINGS_CHANGED: ({ actor }) => `${actor} changed the privacy settings`,
  PROGRAM_FACT_RECORDED: ({ actor, detail }) => {
    const field = NUMERIC_FIELD_LABEL[detail['key'] as NumericField];
    const value = text(detail, 'value');
    return field && value ? `${actor} recorded ${field.toLowerCase()} as ${value}` : `${actor} recorded a program fact`;
  },
  RULE_VERSION_CREATED: ({ actor, detail }) => `${actor} entered the rule version${text(detail, 'label') ? ` ${text(detail, 'label')}` : ''}`,
  REQUIREMENTS_EXTRACTED: ({ actor, detail }) => `${actor} extracted ${count(number(detail, 'requirementCount'), 'requirement') ?? 'requirements'}`,
  REQUIREMENTS_REPLACED: ({ actor, detail }) => {
    const after = Array.isArray(detail['after']) ? detail['after'].length : null;
    return withCount(`${actor} edited a requirement list`, count(after, 'requirement'));
  },
  RULE_STATUS_RECORDED: ({ actor, detail }) => {
    const status = LEGAL_STATUS_LABEL[detail['legalStatus'] as LegalStatus];
    return status ? `${actor} recorded a rule version as ${status.toLowerCase()}` : `${actor} recorded the legal status of a rule version`;
  },
  REQUIREMENTS_APPROVED: ({ actor, detail }) => `${actor} approved ${count(number(detail, 'requirementCount'), 'requirement') ?? 'a requirement list'}`,
  RULE_SOURCE_CREATED: ({ actor, detail, jurisdictionName }) =>
    text(detail, 'jurisdiction') ? `${actor} added a rule source for ${jurisdictionName(text(detail, 'jurisdiction')!)}` : `${actor} added a rule source`,
  RULE_SOURCE_CHECK_REQUESTED: ({ actor }) => `${actor} asked for a rule source check`,
  RULE_SOURCE_ACTIVE_CHANGED: ({ actor, detail }) => (detail['active'] === false ? `${actor} paused a rule source` : `${actor} resumed a rule source`),
  RULE_SOURCE_GOVERNANCE_CHANGED: ({ actor, detail }) => {
    const before = accessOf(detail['before']);
    const after = accessOf(detail['after']);
    return before && after && before !== after
      ? `${actor} changed the access of a rule source from ${ACCESS_WORD[before] ?? before.toLowerCase()} to ${ACCESS_WORD[after] ?? after.toLowerCase()}`
      : `${actor} changed how a rule source is governed`;
  },
  RULE_SOURCES_IMPORTED: ({ actor, detail }) => {
    const imported = number(detail, 'count');
    if (imported === null) { return `${actor} imported a registry of rule sources`; }
    return imported === 0
      ? `${actor} imported a registry of rule sources, and every source in it was already monitored`
      : `${actor} imported a registry of rule sources and added ${count(imported, 'rule source')}`;
  },
  RULE_SOURCE_CHECKED: ({ actor, detail }) => {
    const result = CHECK_RESULT[String(detail['outcome'])];
    const checked = result ? `${actor} checked a rule source: ${result}` : `${actor} checked a rule source`;
    return detail['accessStatus'] === 'UNREVIEWED' ? `${checked} (its access was not reviewed)` : checked;
  },
  RULE_SOURCE_VERSION_FOLLOWED: ({ actor, detail }) =>
    `${actor} found that a rule source points at a newer version${text(detail, 'version') ? ` (${text(detail, 'version')})` : ''} and queued a check of it`,
  ACADEMIC_SOURCE_CREATED: ({ actor, detail }) =>
    `${actor} added the academic export source${text(detail, 'label') ? ` ${text(detail, 'label')}` : ''}`,
  ACADEMIC_SOURCE_CHANGED: ({ actor, detail }) => {
    if (detail['active'] === detail['previousActive']) { return `${actor} changed how often an academic export source runs`; }
    return detail['active'] === false ? `${actor} paused an academic export source` : `${actor} resumed an academic export source`;
  },
  ACADEMIC_SYNC_REQUESTED: ({ actor }) => `${actor} asked for an academic export sync`,
  ACADEMIC_SYNC_COMPLETED: ({ actor, detail }) => `${actor} applied the academic export${text(detail, 'exportId') ? ` ${text(detail, 'exportId')}` : ''}`,
  ACADEMIC_SYNC_FAILED: ({ actor }) => `${actor} could not apply an academic export`,
  ACADEMIC_FACTS_PROPOSED: ({ actor, detail }) =>
    withCount(`${actor} read a catalog document for academic facts`, count(number(detail, 'proposed'), 'proposed fact')),
  ACADEMIC_PROPOSAL_DECIDED: ({ actor, detail }) => {
    const what = PROPOSAL_KIND[String(detail['kind'])] ?? 'academic fact';
    if (detail['decision'] === 'ACCEPTED') { return `${actor} accepted the proposed ${what}`; }
    return detail['decision'] === 'REJECTED' ? `${actor} rejected the proposed ${what}` : `${actor} decided on a proposed ${what}`;
  },
  ASSESSMENT_STARTED: ({ actor, detail }) => {
    const jurisdictions = Array.isArray(detail['jurisdictions']) ? detail['jurisdictions'].length : null;
    return `${actor} started an assessment${jurisdictions ? ` of ${count(jurisdictions, 'jurisdiction')}` : ''}`;
  },
  ASSESSMENT_FINISHED: ({ actor, detail }) => {
    const findings = count(number(detail, 'mappingsProduced'), 'proposed finding');
    return findings ? `${actor} finished an assessment with ${findings}` : `${actor} finished an assessment`;
  },
  REVIEW_RECORDED: ({ actor, detail }) => {
    const decided: Record<DecisionKind, string> = {
      ACCEPTED: `${actor} accepted ${ref(detail)}`,
      EVIDENCE_REQUESTED: `${actor} requested evidence for ${ref(detail)}`,
      GAP_CONFIRMED: `${actor} confirmed a gap on ${ref(detail)}`,
    };
    return decided[detail['kind'] as DecisionKind] ?? `${actor} recorded a decision on ${ref(detail)}`;
  },
  EVIDENCE_PROVIDED: ({ actor, detail }) => `${actor} provided evidence for ${ref(detail)}`,
  DETERMINATION_SIGNED: ({ actor, detail, jurisdictionName }) => {
    const where = text(detail, 'jurisdiction') ? jurisdictionName(text(detail, 'jurisdiction')!) : 'a jurisdiction';
    const outcome = OUTCOME_LABEL[detail['outcome'] as Outcome];
    return outcome ? `${actor} signed ${where}: ${outcome.toLowerCase()}` : `${actor} signed ${where}`;
  },
  DETERMINATION_REOPENED: ({ actor }) => `${actor} reopened a signed determination with a change`,
  REGISTER_EXPORTED: ({ actor, detail }) => withCount(`${actor} downloaded the determination register`, count(number(detail, 'rowCount'), 'row')),
  AUDIT_EXPORTED: ({ actor, detail }) => {
    const rows = count(number(detail, 'rowCount'), 'entry', 'entries');
    return detail['complete'] === false
      ? `${actor} started an audit trail download that stopped${rows ? ` after ${rows}` : ''}`
      : withCount(`${actor} downloaded the audit trail`, rows);
  },
  AUDIT_VERIFIED: ({ actor, detail }) => {
    const base = `${actor} verified the audit trail`;
    if (detail['intact'] === true) { return `${base}: intact`; }
    if (detail['intact'] !== false) { return base; }
    const entry = number(detail, 'firstBrokenSeq');
    return `${base}: broken${entry === null ? '' : ` at entry ${entry}`}`;
  },
  CHANGE_EVENT_CREATED: ({ actor, detail }) => {
    const base = isPathway(detail) ? `${actor} recorded a pathway change`
      : isWithdrawal(detail) ? `${actor} recorded a withdrawal`
      : isRuleStatus(detail) ? `${actor} recorded that a rule is no longer in force`
      : `${actor} recorded a new ${isRule(detail) ? 'rule' : 'course'} version`;
    const reopened = number(detail, 'reopenedDeterminations');
    return reopened ? `${base}, reopening ${count(reopened, 'signed determination')}` : base;
  },
  CHANGE_RERUN_REQUESTED: ({ actor, detail }) => {
    if (isPathway(detail)) { return `${actor} re-ran the assessment for a pathway change`; }
    if (isWithdrawal(detail)) { return `${actor} re-ran the assessment for a withdrawal`; }
    if (isRuleStatus(detail)) { return `${actor} re-ran the assessment for a rule that is no longer in force`; }
    return isRule(detail) ? `${actor} re-ran the assessment for a new rule version` : `${actor} re-ran matching for a new course version`;
  },
  CHANGE_RERUN: ({ actor, detail }) => {
    if (isRule(detail)) {
      const carried = number(detail, 'carriedOver');
      const fresh = number(detail, 'reevaluated');
      return carried !== null && fresh !== null
        ? `${actor} finished a re-run: ${carried} carried over, ${fresh} evaluated again`
        : `${actor} finished a re-run for a new rule version`;
    }
    const course = text(detail, 'courseCode') ?? 'a course';
    const kept = number(detail, 'quotesStillPresent');
    const back = number(detail, 'returnedToReview');
    return kept !== null && back !== null
      ? `${actor} finished re-running ${course}: ${count(kept, 'quote')} still present, ${back} back in review`
      : `${actor} finished re-running ${course}`;
  },
  REPORT_REQUESTED: ({ actor }) => `${actor} requested an evidence report PDF`,
  REPORT_GENERATED: ({ actor }) => `${actor} generated an evidence report PDF`,
  PACKAGE_REQUESTED: ({ actor }) => `${actor} requested an evidence package`,
  PACKAGE_READY: ({ actor }) => `${actor} built an evidence package`,
  PACKAGE_DOWNLOADED: ({ actor }) => `${actor} downloaded an evidence package`,
  REPORT_CHECKED: ({ actor, detail }) => `${actor} checked a report file: ${detail['match'] === true ? 'it matches' : 'no match'}`,
  LLM_CALL_REFUSED: ({ actor, detail }) => {
    const reason = REFUSAL_REASON[String(detail['reason'])];
    return reason ? `${actor} did not make a model call: ${reason}` : `${actor} did not make a model call`;
  },
  TENANT_DATA_MODE_CHANGED: ({ actor, detail }) => {
    const from = MODE_WORD[String(detail['from'])];
    const to = MODE_WORD[String(detail['to'])];
    return from && to ? `${actor} changed the organization's data from ${from} to ${to}` : `${actor} changed the organization's data mode`;
  },
  JOB_FAILED: ({ actor, detail }) => `${actor} could not finish ${JOB_NOUN[String(detail['type'])] ?? 'a background job'}`,
};

/** The short name of each action, for the filter: sentence case, at most four words. */
export const ACTION_LABEL: Record<string, string> = {
  LOGIN_SUCCEEDED: 'Signed in',
  LOGOUT: 'Signed out',
  PASSWORD_SET: 'Password set',
  PASSWORD_REHASHED: 'Password hash upgraded',
  TENANT_CREATED: 'Organization created',
  USER_CREATED: 'User added',
  USER_SETUP_CODE_ISSUED: 'Setup code issued',
  USER_ROLE_CHANGED: 'Role changed',
  USER_DEACTIVATED: 'Access withdrawn',
  USER_REACTIVATED: 'Access restored',
  PROGRAM_CREATED: 'Program created',
  PROGRAM_JURISDICTION_ADDED: 'Target state added',
  COURSE_CREATED: 'Course created',
  COURSE_VERSION_ADDED: 'Course version added',
  PATHWAY_GROUP_CREATED: 'Graduation group added',
  PATHWAY_GROUP_RETIRED: 'Graduation group retired',
  DOCUMENT_UPLOADED: 'Document uploaded',
  DOCUMENT_INGESTED: 'Document text extracted',
  DOCUMENT_PRIVACY_FLAGGED: 'Document held for privacy review',
  DOCUMENT_PRIVACY_CONFIRMED_CLEAN: 'Held document confirmed clean',
  DOCUMENT_PRIVACY_WITHDRAWN: 'Held document withdrawn',
  PRIVACY_SETTINGS_CHANGED: 'Privacy settings changed',
  PROGRAM_FACT_RECORDED: 'Program fact recorded',
  RULE_VERSION_CREATED: 'Rule version entered',
  REQUIREMENTS_EXTRACTED: 'Requirements extracted',
  REQUIREMENTS_REPLACED: 'Requirement list replaced',
  REQUIREMENTS_APPROVED: 'Requirement list approved',
  RULE_STATUS_RECORDED: 'Rule status recorded',
  RULE_SOURCE_CREATED: 'Rule source added',
  RULE_SOURCE_CHECK_REQUESTED: 'Rule source check requested',
  RULE_SOURCE_ACTIVE_CHANGED: 'Rule source paused or resumed',
  RULE_SOURCE_GOVERNANCE_CHANGED: 'Rule source governance changed',
  RULE_SOURCES_IMPORTED: 'Rule sources imported',
  RULE_SOURCE_CHECKED: 'Rule source checked',
  RULE_SOURCE_VERSION_FOLLOWED: 'Rule source version followed',
  ACADEMIC_SOURCE_CREATED: 'Academic source added',
  ACADEMIC_SOURCE_CHANGED: 'Academic source changed',
  ACADEMIC_SYNC_REQUESTED: 'Academic sync requested',
  ACADEMIC_SYNC_COMPLETED: 'Academic export applied',
  ACADEMIC_SYNC_FAILED: 'Academic sync failed',
  ACADEMIC_FACTS_PROPOSED: 'Catalog facts proposed',
  ACADEMIC_PROPOSAL_DECIDED: 'Catalog fact decided',
  ASSESSMENT_STARTED: 'Assessment started',
  ASSESSMENT_FINISHED: 'Assessment finished',
  REVIEW_RECORDED: 'Review decision recorded',
  EVIDENCE_PROVIDED: 'Evidence provided',
  DETERMINATION_SIGNED: 'Determination signed',
  DETERMINATION_REOPENED: 'Determination reopened',
  REGISTER_EXPORTED: 'Register downloaded',
  AUDIT_EXPORTED: 'Audit trail downloaded',
  AUDIT_VERIFIED: 'Audit trail verified',
  CHANGE_EVENT_CREATED: 'Change recorded',
  CHANGE_RERUN_REQUESTED: 'Re-run requested',
  CHANGE_RERUN: 'Re-run finished',
  REPORT_REQUESTED: 'Evidence report requested',
  REPORT_GENERATED: 'Evidence report generated',
  PACKAGE_REQUESTED: 'Evidence package requested',
  PACKAGE_READY: 'Evidence package built',
  PACKAGE_DOWNLOADED: 'Evidence package downloaded',
  REPORT_CHECKED: 'Report file checked',
  LLM_CALL_REFUSED: 'Model call refused',
  TENANT_DATA_MODE_CHANGED: 'Data mode changed',
  JOB_FAILED: 'Background job failed',
};

/** "Some new action" for an action this build does not know yet. */
export function actionLabel(action: string): string {
  return ACTION_LABEL[action] ?? capitalize(humanize(action));
}

/**
 * The entry as one sentence. An action this build does not know yet reads "Dana Whitfield: Something new": the
 * action's words, never its detail, so no raw JSON reaches the screen.
 */
export function auditSentence(action: string, input: SentenceInput): string {
  const sentence = AUDIT_SENTENCES[action];
  return sentence ? sentence(input) : `${input.actor}: ${actionLabel(action)}`;
}

export function capitalize(value: string): string {
  return value.charAt(0).toUpperCase() + value.slice(1);
}
