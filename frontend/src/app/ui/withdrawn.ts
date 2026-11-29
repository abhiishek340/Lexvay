import { Component, computed, input } from '@angular/core';
import { Withdrawal } from '../core/models';
import { MarkShapeIcon } from './mark-shape';

/**
 * "Withdrawn by export e-2 on 28 Nov 2026". The date is the day in UTC, the day the server names when it refuses to
 * assess a withdrawn program.
 */
export function withdrawnText(withdrawal: Withdrawal): string {
  const day = new Date(withdrawal.at).toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC' });
  return `Withdrawn by export ${withdrawal.exportId} on ${day}`;
}

/**
 * A record an academic export withdrew (AC-2b): the outline square of a state that is left out, in ink-2, and the words
 * (or, compact, the one word).
 * Neutral on purpose: a withdrawal is the institution's change, not a finding. The record stays where it is listed.
 *   <lx-withdrawn [withdrawal]="course.withdrawn" />
 */
@Component({
  selector: 'lx-withdrawn',
  imports: [MarkShapeIcon],
  template: `<lx-mark-shape class="lx-mark" shape="open-square" /><span>{{ compact() ? 'withdrawn' : text() }}</span>`,
  host: { 'data-testid': 'withdrawn', '[attr.title]': 'compact() ? text() : null' },
  styles: `
    :host { display: inline-flex; align-items: flex-start; gap: 8px; font-size: 13px; line-height: 20px; font-weight: 400; color: var(--p-lx-ink-2); }
    /* On the first line however the words wrap: 5 px down centres the 10 px mark on a 20 px line. */
    .lx-mark { margin-top: 5px; color: var(--p-lx-ink-2); }
  `,
})
export class Withdrawn {
  readonly withdrawal = input.required<Withdrawal>();
  /** Just the word "withdrawn", for beside a course code in a table; the full sentence is the title. */
  readonly compact = input(false);
  readonly text = computed(() => withdrawnText(this.withdrawal()));
}

/** Why a withdrawn program offers no Run assessment: the server refuses a new one (AC-2b) and keeps every earlier record. */
export const WITHDRAWN_PROGRAM_REASON = 'Run assessment is not offered: the export withdrew this program. Its earlier assessments and signed determinations stay as they are.';

/**
 * The notice at the top of a withdrawn program's setup and overview: the withdrawn line, then why it is not assessed,
 * in words. Plain text between the title and the page; no box, no colour.
 */
@Component({
  selector: 'lx-program-withdrawn',
  imports: [Withdrawn],
  template: `<lx-withdrawn [withdrawal]="withdrawal()" /><p>{{ reason }}</p>`,
  host: { 'data-testid': 'program-withdrawn', role: 'note' },
  styles: `
    :host { display: flex; flex-direction: column; gap: 4px; margin-bottom: 24px; }
    lx-withdrawn { font-size: 14px; color: var(--p-lx-ink); }
    p { max-width: 72ch; font-size: 13px; line-height: 20px; color: var(--p-lx-ink-2); }
  `,
})
export class ProgramWithdrawn {
  readonly withdrawal = input.required<Withdrawal>();
  readonly reason = WITHDRAWN_PROGRAM_REASON;
}
