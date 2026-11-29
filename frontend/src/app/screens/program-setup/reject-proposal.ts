import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, effect, inject, input, model, output, signal, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ButtonDirective, ButtonLabel } from 'primeng/button';
import { Dialog } from 'primeng/dialog';
import { Message } from 'primeng/message';
import { Textarea } from 'primeng/textarea';
import { Proposal } from '../../core/models';
import { problemDetail } from '../../core/problem';
import { REASON_MAX, factText, reasonProblem } from './catalog-model';
import { SetupStore } from './setup-store';

/**
 * "Reject" on a proposed fact: the person says why, and the rejection is recorded with the reason (POST
 * /proposals/{id}/decision). Nothing in the program changes. A refusal about the reason stays in the dialog; any other
 * refusal (a 409: decided meanwhile) closes it and is said under the proposal's row, as an acceptance's is.
 */
@Component({
  selector: 'lx-reject-proposal',
  imports: [FormsModule, ButtonDirective, ButtonLabel, Dialog, Message, Textarea],
  template: `
    <p-dialog header="Reject proposed fact" [visible]="visible()" (visibleChange)="visible.set($event)" (onShow)="focusReason()" (onHide)="closed.emit()" [modal]="true"
              [draggable]="false" [resizable]="false" [style]="{ width: '34rem', maxWidth: 'calc(100vw - 32px)' }" appendTo="body"
              closeAriaLabel="Cancel rejecting">
      <form id="reject-proposal-form" class="lx-form" (ngSubmit)="submit()" novalidate>
        @if (proposal()) { <p class="lx-reject-fact" data-testid="reject-fact">{{ fact() }}</p> }
        <div class="lx-field">
          <label for="reject-reason" class="lx-field-label">Reason</label>
          <textarea pTextarea id="reject-reason" rows="3" [ngModel]="reason()" [ngModelOptions]="{ standalone: true }" (ngModelChange)="reason.set($event); problem.set(null)"
                    [invalid]="!!problem()" [attr.aria-describedby]="problem() ? 'reject-reason-hint reject-reason-error' : 'reject-reason-hint'"
                    [attr.maxlength]="max" [fluid]="true"></textarea>
          <p class="lx-meta" id="reject-reason-hint">Kept with the decision in the audit trail.</p>
          @if (problem(); as e) { <p-message id="reject-reason-error" severity="error" size="small" variant="simple">{{ e }}</p-message> }
        </div>
      </form>
      <ng-template #footer>
        <button pButton type="button" severity="secondary" [outlined]="true" (click)="visible.set(false)"><span pButtonLabel>Cancel</span></button>
        <button pButton type="submit" form="reject-proposal-form" [disabled]="busy()" [loading]="busy()"><span pButtonLabel>Reject</span></button>
      </ng-template>
    </p-dialog>
  `,
  styleUrl: '../../ui/form-dialog.css',
  styles: `
    .lx-reject-fact { font-weight: 500; overflow-wrap: anywhere; }
    textarea { resize: vertical; }
  `,
})
export class RejectProposalDialog {
  private readonly store = inject(SetupStore);

  readonly visible = model(false);
  readonly proposal = input<Proposal | null>(null);
  readonly rejected = output<Proposal>();
  /** A refusal that is not about the reason; the dialog has closed, and the row says it. */
  readonly refused = output<string>();
  readonly closed = output<void>();

  readonly max = REASON_MAX;
  readonly fact = computed(() => { const p = this.proposal(); return p ? factText(p) : ''; });
  readonly reason = signal('');
  readonly problem = signal<string | null>(null);
  readonly busy = signal(false);

  constructor() {
    // Every opening starts afresh.
    effect(() => {
      if (!this.visible()) { return; }
      untracked(() => {
        this.reason.set('');
        this.problem.set(null);
      });
    });
  }

  /** The reason is what the dialog asks for, so it takes the focus on opening and after a refusal. */
  focusReason(): void {
    requestAnimationFrame(() => document.getElementById('reject-reason')?.focus());
  }

  async submit(): Promise<void> {
    const proposal = this.proposal();
    if (!proposal || this.busy()) { return; }
    const problem = reasonProblem(this.reason());
    this.problem.set(problem);
    if (problem) {
      this.focusReason();
      return;
    }
    this.busy.set(true);
    try {
      const decided = await this.store.decideProposal(proposal.id, { decision: 'REJECTED', reason: this.reason().trim() });
      this.visible.set(false);
      this.rejected.emit(decided);
    } catch (e: unknown) {
      const detail = problemDetail(e, 'The fact could not be rejected.');
      if (e instanceof HttpErrorResponse && e.status === 400) {
        this.problem.set(detail);
      } else {
        this.visible.set(false);
        this.refused.emit(detail);
      }
    } finally {
      this.busy.set(false);
    }
  }
}
