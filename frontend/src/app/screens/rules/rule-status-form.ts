import { LEGAL_STATUS_LABEL } from '../../core/labels';
import { LegalStatus, RuleStatusBody, RuleVersionView } from '../../core/models';

/** What a version's legal position shows for a value nobody recorded. */
export const NOT_RECORDED = 'Not recorded';

/** A status as a word; UNKNOWN reads "Not recorded", so nothing unknown is ever called in force. */
export function legalStatusWord(status: LegalStatus): string {
  return status === 'UNKNOWN' ? NOT_RECORDED : LEGAL_STATUS_LABEL[status];
}

/** One fact of a version's legal position; `document` is a citation, set in Document type. */
export interface LegalFact { readonly term: string; readonly value: string; readonly recorded: boolean; readonly document?: boolean }

/**
 * The legal position under a version's title: its status, effective from and to, published and adopted only when set,
 * where the dates come from, and when the text was observed. Unknown values read "Not recorded".
 */
export function legalFacts(v: Pick<RuleVersionView, 'legalStatus' | 'effectiveFrom' | 'effectiveTo' | 'publishedAt' | 'adoptedAt' | 'datesBasis'>,
  observed: string | null): LegalFact[] {
  const fact = (term: string, value: string | null, document = false): LegalFact =>
    ({ term, value: value ?? NOT_RECORDED, recorded: value !== null, document });
  return [
    { term: 'Legal status', value: legalStatusWord(v.legalStatus), recorded: v.legalStatus !== 'UNKNOWN' },
    fact('Effective from', v.effectiveFrom),
    fact('Effective to', v.effectiveTo),
    ...(v.publishedAt ? [fact('Published', v.publishedAt)] : []),
    ...(v.adoptedAt ? [fact('Adopted', v.adoptedAt)] : []),
    fact('Text observed', observed),
    fact('Source of the dates', v.datesBasis, true),
  ];
}

/** The status dialog states the whole position again; it starts from the current one. */
export interface StatusForm {
  legalStatus: LegalStatus | null;
  effectiveFrom: string | null;
  effectiveTo: string | null;
  publishedAt: string | null;
  adoptedAt: string | null;
  datesBasis: string;
}
export type StatusField = keyof StatusForm;

export function statusForm(v: Pick<RuleVersionView, 'legalStatus' | 'effectiveFrom' | 'effectiveTo' | 'publishedAt' | 'adoptedAt' | 'datesBasis'>): StatusForm {
  return {
    legalStatus: v.legalStatus, effectiveFrom: v.effectiveFrom, effectiveTo: v.effectiveTo, publishedAt: v.publishedAt, adoptedAt: v.adoptedAt,
    datesBasis: v.datesBasis ?? '',
  };
}

/** The server's two rules (LegalPosition): a date needs its basis, and a rule ends after it begins. */
export function statusProblems(form: StatusForm): Partial<Record<StatusField, string>> {
  const problems: Partial<Record<StatusField, string>> = {};
  if (!form.legalStatus) { problems.legalStatus = 'Choose where the rule stands in law.'; }
  const dated = [form.effectiveFrom, form.effectiveTo, form.publishedAt, form.adoptedAt].some((d) => d);
  if (dated && !form.datesBasis.trim()) { problems.datesBasis = 'Say where the dates come from: a date needs its basis.'; }
  if (form.datesBasis.trim().length > 1000) { problems.datesBasis = 'The source of the dates is longer than 1 000 characters.'; }
  if (form.effectiveFrom && form.effectiveTo && form.effectiveTo <= form.effectiveFrom) { problems.effectiveTo = 'The end date must be after the effective date.'; }
  return problems;
}

export function toRuleStatus(form: StatusForm): RuleStatusBody {
  const basis = form.datesBasis.trim();
  return {
    legalStatus: form.legalStatus ?? 'UNKNOWN', effectiveFrom: form.effectiveFrom || null, effectiveTo: form.effectiveTo || null,
    publishedAt: form.publishedAt || null, adoptedAt: form.adoptedAt || null, datesBasis: basis || null,
  };
}

/** Which field a refusal of POST /rule-versions/{id}/status is about. */
export const STATUS_WORDS: readonly { field: StatusField; pattern: RegExp }[] = [
  { field: 'datesBasis', pattern: /basis|where the dates/i },
  { field: 'effectiveTo', pattern: /end date/i },
  { field: 'legalStatus', pattern: /legal status/i },
];
