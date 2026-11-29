import { Component, computed, input } from '@angular/core';

/** An error interrupts (an alert); a notice waits its turn (a status). */
export type MessageSeverity = 'error' | 'warn';

/**
 * A sentence about what just happened, beside what it is about (DESIGN.md "States and feedback", D-737): plain text with
 * no box, fill or icon. An error is the server's sentence in `missing` and is announced at once as an alert; a notice is
 * ink-2 and announced politely as a status. There is no warning colour. Small is meta size, under a field it explains.
 *   <lx-message severity="error">The list could not be saved.</lx-message>
 *   <lx-message id="name-error" severity="error" size="small">{{ problem }}</lx-message>
 */
@Component({
  selector: 'lx-message',
  template: `<ng-content />`,
  host: {
    'class': 'lx-message',
    '[attr.role]': 'role()',
    '[attr.data-severity]': 'severity()',
    '[class.lx-message-small]': "size() === 'small'",
  },
  styles: `
    /* It rises in once; filling only backwards, it keeps no transform afterwards, so the browser never moves the
       words, or what follows them, onto a compositing layer of their own. */
    :host {
      display: block; font-size: 13px; line-height: 20px; font-weight: 400; color: var(--lx-ink-2);
      animation: lx-rise-in var(--lx-t) var(--lx-ease) backwards;
    }
    :host([data-severity='error']) { color: var(--lx-missing); }
    :host(.lx-message-small) { font-size: 12px; }
  `,
})
export class Message {
  readonly severity = input.required<MessageSeverity>();
  /** Small sets the words in 12 px, for a message under the field it is about. */
  readonly size = input<'small'>();

  readonly role = computed(() => (this.severity() === 'error' ? 'alert' : 'status'));
}
