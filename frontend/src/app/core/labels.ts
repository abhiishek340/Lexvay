import { formatDate } from '@angular/common';
import { DecisionKind, DeterminationStatus, Finding, LegalStatus, NumericField, NumericOperator, Outcome, RequirementScope, RequirementType, Role, RuleNoLongerInForce } from './models';

/** Plain wording (spec section 9): the two phrases the spec forbids never appear anywhere in the UI. */
export const FINDING_LABEL: Record<Finding, string> = {
  EVIDENCE_FOUND: 'Evidence found',
  EVIDENCE_MISSING: 'Evidence missing',
  AMBIGUOUS: 'Ambiguous',
};

export const DECISION_LABEL: Record<DecisionKind, string> = {
  ACCEPTED: 'Accepted',
  EVIDENCE_REQUESTED: 'Evidence requested',
  GAP_CONFIRMED: 'Gap confirmed',
};

export const OUTCOME_LABEL: Record<Outcome, string> = {
  MEETS: 'Determined to meet',
  DOES_NOT_MEET: 'Determined not to meet',
  NOT_DETERMINED: 'No determination made',
};

export const STATUS_LABEL: Record<DeterminationStatus, string> = {
  SIGNED: 'Signed',
  REOPENED: 'Reopened',
};

export const ROLE_LABEL: Record<Role, string> = {
  CONTRIBUTOR: 'Contributor',
  REVIEWER: 'Reviewer',
  SIGNER: 'Signer',
  ADMIN: 'Administrator',
};

export const REQUIREMENT_TYPE_LABEL: Record<RequirementType, string> = {
  NUMERIC: 'Numeric',
  SUPERVISED_HOURS: 'Supervised hours',
  SUBJECT: 'Subject',
  ACCREDITATION: 'Accreditation',
  JURISDICTION_SPECIFIC: 'Jurisdiction specific',
};

/** A requirement's scope in words (LAW-3), in the order the list editor offers them. */
export const REQUIREMENT_SCOPE_LABEL: Record<RequirementScope, string> = {
  PROGRAM_EDUCATION: 'Program education',
  APPLICANT_CONDITION: 'Applicant condition',
  POST_DEGREE: 'After the degree',
  OUTSIDE_EVIDENCE_SCOPE: 'Outside what evidence can show',
};

/** The types whose requirement is a number the rules engine checks (field, operator, value). */
export const NUMERIC_TYPES: readonly RequirementType[] = ['NUMERIC', 'SUPERVISED_HOURS'];

export const NUMERIC_FIELD_LABEL: Record<NumericField, string> = {
  TOTAL_CREDITS: 'Total credits',
  PRACTICUM_HOURS: 'Practicum hours',
  INTERNSHIP_HOURS: 'Internship hours',
};

export const NUMERIC_OPERATORS: readonly NumericOperator[] = ['>=', '>', '=', '<=', '<'];

/** "Internship hours >= 600": how a numeric check is written wherever one is shown. */
export function numericCheck(r: { numericField: NumericField | null; numericOperator: NumericOperator | null; numericValue: number | null }): string | null {
  return r.numericField && r.numericOperator && r.numericValue !== null ? `${NUMERIC_FIELD_LABEL[r.numericField]} ${r.numericOperator} ${r.numericValue}` : null;
}

export const LEGAL_STATUS_LABEL: Record<LegalStatus, string> = {
  PROPOSED: 'Proposed',
  FINAL_NOT_EFFECTIVE: 'Final, not yet in effect',
  IN_FORCE: 'In force',
  SUPERSEDED: 'Superseded in law',
  REPEALED: 'Repealed',
  WITHDRAWN: 'Withdrawn',
  UNKNOWN: 'Status not recorded',
};

/** The word for why a cited rule is out of force: its recorded status, or "Expired" when its end date passed under a final status. */
export const OUT_OF_FORCE_LABEL: Record<RuleNoLongerInForce['status'], string> = {
  PROPOSED: LEGAL_STATUS_LABEL.PROPOSED,
  SUPERSEDED: LEGAL_STATUS_LABEL.SUPERSEDED,
  REPEALED: LEGAL_STATUS_LABEL.REPEALED,
  WITHDRAWN: LEGAL_STATUS_LABEL.WITHDRAWN,
  UNKNOWN: LEGAL_STATUS_LABEL.UNKNOWN,
  EXPIRED: 'Expired',
};

/** Why a determination was reopened when its law ended, as every screen words it: "Law cited is no longer in force: Repealed on 1 Dec 2026". */
export function lawNoLongerInForce(cause: RuleNoLongerInForce | null | undefined): string | null {
  return cause ? `Law cited is no longer in force: ${OUT_OF_FORCE_LABEL[cause.status]} on ${formatDate(cause.on, 'd MMM y', 'en-US')}` : null;
}

/**
 * "CLINICAL_MENTAL_HEALTH_COUNSELING" becomes "Clinical mental health counseling license". A license type already named
 * in words that end in "license" (as an export may name it, AC-2) keeps its own last word.
 */
export function licenseLabel(program: { licenseType: string }): string {
  const words = humanize(program.licenseType);
  return `${words.charAt(0).toUpperCase()}${words.slice(1)}${/\blicen[cs]e$/.test(words) ? '' : ' license'}`;
}

/** "COURSE_VERSION" and "courseVersion" both become "course version". */
export function humanize(value: string): string {
  return value.replace(/([a-z])([A-Z])/g, '$1 $2').replace(/_/g, ' ').toLowerCase();
}
