import { PrivacyState } from './models';

/** The one line shown wherever a person can put a document or text into the product (PRIV-1). */
export const CURRICULUM_NOTICE = 'Curriculum documents only. Do not upload student work, evaluations, hour logs or rosters.';

/** What each rule of the server's privacy screen looked for; the server sends the code and never what matched. */
const REASON_LABEL: Record<string, string> = {
  SSN_SHAPE: 'a Social Security number shape',
  DATE_OF_BIRTH: 'a date of birth',
  STUDENT_ID_PATTERN: 'a student ID',
  NON_STAFF_EMAIL: 'an email address outside the staff domains',
  ROSTER_HEADING: 'a roster or grade heading',
  SIGNED_EVALUATION_BLOCK: 'a named evaluation or a filled signature line',
  MANY_PERSON_NAMES: 'many personal names',
};

/** A document the screen holds, or an administrator withdrew: out of search, out of what a model reads, out of packages. */
export function isHeld(privacy: PrivacyState | null): boolean {
  return privacy !== null && privacy.kind !== 'CONFIRMED_CLEAN';
}

/** "Held for privacy review: a roster or grade heading, a date of birth". */
export function privacyLine(privacy: PrivacyState): string {
  const reasons = privacy.reasons.map((code) => REASON_LABEL[code] ?? 'student data').join(', ');
  switch (privacy.kind) {
    case 'SCREEN_FLAGGED': return `Held for privacy review: ${reasons}`;
    case 'WITHDRAWN': return `Withdrawn, it holds student data: ${reasons}`;
    case 'CONFIRMED_CLEAN': return `Checked by an administrator, no student data (held for: ${reasons})`;
  }
}
