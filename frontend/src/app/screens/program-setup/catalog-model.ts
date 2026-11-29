import { formatDate } from '@angular/common';
import { JobResult, ManifestEntry, ManifestKind, Proposal, ProposalKind, ProposedMember, ProposeFactsResult, Quantity, Role } from '../../core/models';
import { isHeld } from '../../core/privacy';
import { MarkShape } from '../../ui/mark-shape';
import { MarkTone } from '../../ui/status-mark';
import { SetupDocument } from './setup-model';

/** The document kinds the catalog reader reads (D-606); a syllabus or an accreditation letter is not a catalog. */
const CATALOG_KINDS: readonly string[] = ['DEGREE_PLAN', 'HANDBOOK'];

/** Reading a catalog and deciding on what it proposes is an administrator's or a reviewer's act, as the server has it (D-613). */
export function canActOnCatalog(role: Role | null): boolean {
  return role === 'ADMIN' || role === 'REVIEWER';
}

/** The program's degree plans and handbooks the reader can be asked to read; an export's withdrawals and held documents (PRIV-1) are left out. */
export function catalogDocuments(documents: readonly SetupDocument[]): SetupDocument[] {
  return documents.filter((d) => CATALOG_KINDS.includes(d.document.kind) && !d.document.withdrawn && !isHeld(d.document.privacy));
}

/** The proposals in the order the step lists them, one heading per kind of fact, empty headings left out. */
const GROUPS: readonly { readonly key: string; readonly heading: string; readonly kinds: readonly ProposalKind[] }[] = [
  { key: 'total', heading: 'Total credits', kinds: ['PROGRAM_TOTAL_CREDITS'] },
  { key: 'required', heading: 'Required courses', kinds: ['REQUIRED_COURSE'] },
  { key: 'groups', heading: 'Choice groups', kinds: ['CHOICE_GROUP'] },
  { key: 'hours', heading: 'Practicum and internship hours', kinds: ['PRACTICUM_HOURS', 'INTERNSHIP_HOURS'] },
  { key: 'descriptions', heading: 'Course descriptions', kinds: ['COURSE_DESCRIPTION'] },
];

export interface ProposalGroup { readonly key: string; readonly heading: string; readonly proposals: readonly Proposal[] }

/** Within a heading the facts read as the documents do: by file, then page, then where on the page. */
export function groupProposals(proposals: readonly Proposal[]): ProposalGroup[] {
  const ordered = [...proposals].sort((a, b) => a.filename.localeCompare(b.filename) || a.documentId.localeCompare(b.documentId)
    || a.pageNumber - b.pageNumber || a.charStart - b.charStart);
  return GROUPS.map((g) => ({ key: g.key, heading: g.heading, proposals: ordered.filter((p) => g.kinds.includes(p.kind)) }))
    .filter((g) => g.proposals.length > 0);
}

/** A number as the page states it, or a range as a range ("3–4"): never averaged, rounded or narrowed (rule 3). */
export function quantityText(q: Quantity): string {
  return q.min === q.max ? String(q.min) : `${q.min}–${q.max}`;
}

/**
 * A course's credits in words: "3 credits"; a range is shown as one and said to stay unrecorded, because accepting it
 * records the course with its credits not set (D-610); "credits not stated" when the page lists the course without them.
 */
export function creditsText(credits: Quantity | null): string {
  if (credits === null) { return 'credits not stated'; }
  if (credits.min !== credits.max) { return `Credits: ${quantityText(credits)}, not recorded until a person sets them`; }
  return `${credits.min} ${credits.min === 1 ? 'credit' : 'credits'}`;
}

/** "COUN 645 · Group Methods · 3 credits". */
export function memberText(member: ProposedMember): string {
  return [member.code, member.title, creditsText(member.credits)].join(' · ');
}

/** The fact in plain words, one line, as the page states it. A group's members follow on their own lines (memberText). */
export function factText(proposal: Proposal): string {
  switch (proposal.kind) {
    // A number under its kind's heading reads as a phrase, not as the heading again ("Total credits" over "60 credits in total").
    case 'PROGRAM_TOTAL_CREDITS': return `${proposal.payload.credits} ${proposal.payload.credits === 1 ? 'credit' : 'credits'} in total`;
    case 'PRACTICUM_HOURS': return `${proposal.payload.hours} practicum ${proposal.payload.hours === 1 ? 'hour' : 'hours'}`;
    case 'INTERNSHIP_HOURS': return `${proposal.payload.hours} internship ${proposal.payload.hours === 1 ? 'hour' : 'hours'}`;
    case 'REQUIRED_COURSE': return [proposal.payload.code, proposal.payload.title, creditsText(proposal.payload.credits)].join(' · ');
    case 'CHOICE_GROUP': {
      const g = proposal.payload;
      const codes = g.members.map((m) => m.code).join(', ');
      return g.rule === 'CHOOSE_COUNT' ? `Choose ${g.minCount} of ${codes}` : `Choose ${g.minCredits} credits of ${codes}`;
    }
    case 'COURSE_DESCRIPTION': return `Description of ${proposal.payload.code}`;
  }
}

/** Where a proposal stands, as a mark and the words beside it. */
export interface DecisionView { readonly shape: MarkShape; readonly tone: MarkTone; readonly text: string }

/**
 * "Proposed" (the not-reviewed ring), "Accepted by Priya Raman on 28 Nov 2026" (the accepted disc), "Rejected by … on …:
 * <reason>" (the neutral outline square of a fact left out: a rejection is not missing evidence, so it never takes that colour).
 */
export function decisionView(proposal: Proposal): DecisionView {
  const d = proposal.decision;
  if (!d) { return { shape: 'ring', tone: 'quiet', text: 'Proposed' }; }
  // The date never breaks across lines: its spaces are no-break spaces.
  const by = `${d.decidedByName ?? 'a former account'} on ${formatDate(d.decidedAt, 'd MMM y', 'en-US').replace(/ /g, ' ')}`;
  return d.outcome === 'ACCEPTED'
    ? { shape: 'disc', tone: 'found', text: `Accepted by ${by}` }
    : { shape: 'open-square', tone: 'neutral', text: `Rejected by ${by}: ${d.reason ?? ''}` };
}

/** An acceptance that found every record already saying the same wrote nothing; the row says so rather than imply it added something. */
export function alreadyRecorded(proposal: Proposal): boolean {
  return proposal.decision?.outcome === 'ACCEPTED' && proposal.applied.length > 0 && proposal.applied.every((a) => a.effect === 'MATCHED');
}

/** The Catalog step's line in the step list. */
export function catalogSummary(proposals: readonly Proposal[]): string {
  if (proposals.length === 0) { return 'Not read'; }
  const open = proposals.filter((p) => !p.decision).length;
  return open > 0 ? `${open} to decide` : `${proposals.length} decided`;
}

export const REASON_MAX = 500;

/** What is wrong with a rejection's reason, as the server would refuse it; null when it may be sent. */
export function reasonProblem(reason: string): string | null {
  const trimmed = reason.trim();
  if (!trimmed) { return 'Enter a reason.'; }
  return trimmed.length > REASON_MAX ? `The reason has at most ${REASON_MAX} characters.` : null;
}

/** The counts a finished reading's job reports; null when the job carries none, whatever the reason. */
export function readingCounts(job: { readonly result: JobResult | null }): ProposeFactsResult | null {
  return job.result?.type === 'PROPOSE_ACADEMIC_FACTS' ? job.result : null;
}

/** "9 facts proposed", "1 fact proposed, 2 dropped because their text could not be found"; counts unknown say only that it finished. */
export function readingText(counts: ProposeFactsResult | null): string {
  if (!counts) { return 'Read. What it found is listed below.'; }
  const proposed = counts.proposed === 0 ? 'No new facts proposed' : `${counts.proposed} ${counts.proposed === 1 ? 'fact' : 'facts'} proposed`;
  if (counts.dropped === 0) { return proposed; }
  return `${proposed}, ${counts.dropped} dropped because ${counts.dropped === 1 ? 'its text' : 'their text'} could not be found`;
}

export const MANIFEST_KIND_LABEL: Readonly<Record<ManifestKind, string>> = {
  CATALOG_YEAR: 'Catalog year',
  PROGRAM_TOTAL_CREDITS: 'Total credits',
  PRACTICUM_HOURS: 'Practicum hours',
  INTERNSHIP_HOURS: 'Internship hours',
  SUPERVISION_POLICY: 'Supervision policy',
  COURSE_DESCRIPTION: 'Course description',
  COURSE_CREDITS: 'Course credits',
  GROUP_MINIMUM: 'Group minimum',
};

/** "Course description · COUN 601"; the kind alone when the entry is about the program. */
export function manifestTitle(entry: ManifestEntry): string {
  const kind = MANIFEST_KIND_LABEL[entry.kind];
  return entry.subject ? `${kind} · ${entry.subject}` : kind;
}
