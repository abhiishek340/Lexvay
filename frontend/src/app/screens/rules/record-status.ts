import { Component, effect, inject, input, model, output, signal, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ButtonDirective, ButtonLabel } from 'primeng/button';
import { DatePicker } from 'primeng/datepicker';
import { Dialog } from 'primeng/dialog';
import { Message } from 'primeng/message';
import { Select } from 'primeng/select';
import { Textarea } from 'primeng/textarea';
import { firstValueFrom } from 'rxjs';
import { ApiService } from '../../core/api.service';
import { LegalStatus, RuleVersionView } from '../../core/models';
import { problemDetail } from '../../core/problem';
import { problemFieldOf } from '../../core/problem-field';
import { STATUS_WORDS, StatusField, StatusForm, legalStatusWord, statusForm, statusProblems, toRuleStatus } from './rule-status-form';

const STATUSES: LegalStatus[] = ['PROPOSED', 'FINAL_NOT_EFFECTIVE', 'IN_FORCE', 'SUPERSEDED', 'REPEALED', 'WITHDRAWN', 'UNKNOWN'];
const FIELD_ORDER: StatusField[] = ['legalStatus', 'effectiveFrom', 'effectiveTo', 'publishedAt', 'adoptedAt', 'datesBasis'];
const DATES: readonly { field: 'effectiveFrom' | 'effectiveTo' | 'publishedAt' | 'adoptedAt'; label: string }[] = [
  { field: 'effectiveFrom', label: 'Effective from' }, { field: 'effectiveTo', label: 'Effective to' },
  { field: 'publishedAt', label: 'Published' }, { field: 'adoptedAt', label: 'Adopted' },
];

/**
 * "Record status" (REVIEWER, ADMIN): states a version's legal position again, with the source of its dates (POST
 * /rule-versions/{id}/status). The server appends it; the earlier positions stay in the audit trail, never edited.
 */
@Component({
  selector: 'lx-record-status',
  imports: [FormsModule, ButtonDirective, ButtonLabel, DatePicker, Dialog, Message, Select, Textarea],
  template: `
    <p-dialog header="Record status" [visible]="visible()" (visibleChange)="visible.set($event)" (onHide)="closed.emit()" [modal]="true" [draggable]="false"
              [resizable]="false" [style]="{ width: '34rem', maxWidth: 'calc(100vw - 32px)' }" appendTo="body" closeAriaLabel="Cancel recording a status">
      @let f = form();
      @let p = problems();
      <form id="record-status-form" class="lx-form" (ngSubmit)="submit()" novalidate>
        @if (general(); as g) { <p-message severity="error" data-testid="record-status-error">{{ g }}</p-message> }
        <div class="lx-field">
          <span id="st-legalStatus-label" class="lx-field-label">Legal status</span>
          <p-select inputId="st-legalStatus" ariaLabelledBy="st-legalStatus-label" [options]="statuses" optionLabel="label" optionValue="value"
                    [ngModel]="f.legalStatus" [ngModelOptions]="{ standalone: true }" (ngModelChange)="set('legalStatus', $event)" [invalid]="!!p.legalStatus"
                    appendTo="body" [fluid]="true" />
          @if (p.legalStatus; as e) { <p-message severity="error" size="small" variant="simple">{{ e }}</p-message> }
        </div>
        <div class="lx-field-row lx-even lx-dates">
          @for (d of dates; track d.field) {
            <div class="lx-field">
              <label [for]="'st-' + d.field" class="lx-field-label">{{ d.label }}</label>
              <p-datepicker [inputId]="'st-' + d.field" [ngModel]="f[d.field]" [ngModelOptions]="{ standalone: true }" (ngModelChange)="set(d.field, $event || null)"
                            dataType="string" dateFormat="yy-mm-dd" placeholder="yyyy-mm-dd" [showClear]="true" [invalid]="!!p[d.field]" appendTo="body" [fluid]="true" />
              @if (p[d.field]; as e) { <p-message severity="error" size="small" variant="simple">{{ e }}</p-message> }
            </div>
          }
        </div>
        <div class="lx-field">
          <label for="st-datesBasis" class="lx-field-label">Source of the dates</label>
          <textarea pTextarea id="st-datesBasis" class="lx-rule-input" rows="2" [ngModel]="f.datesBasis" [ngModelOptions]="{ standalone: true }"
                    (ngModelChange)="set('datesBasis', $event)" [invalid]="!!p.datesBasis" [fluid]="true"
                    [attr.aria-describedby]="p.datesBasis ? 'st-datesBasis-hint st-datesBasis-error' : 'st-datesBasis-hint'"></textarea>
          <p class="lx-meta" id="st-datesBasis-hint">The notice, section or bulletin that states the dates. Required when a date is set.</p>
          @if (p.datesBasis; as e) { <p-message id="st-datesBasis-error" severity="error" size="small" variant="simple">{{ e }}</p-message> }
        </div>
      </form>
      <ng-template #footer>
        <button pButton type="button" severity="secondary" [outlined]="true" (click)="visible.set(false)"><span pButtonLabel>Cancel</span></button>
        <button pButton type="submit" form="record-status-form" [disabled]="busy()" [loading]="busy()"><span pButtonLabel>Record status</span></button>
      </ng-template>
    </p-dialog>
  `,
  styleUrl: '../../ui/form-dialog.css',
})
export class RecordStatusDialog {
  private readonly api = inject(ApiService);

  readonly visible = model(false);
  readonly version = input.required<RuleVersionView>();
  readonly recorded = output<void>();
  readonly closed = output<void>();

  readonly statuses = STATUSES.map((value) => ({ value, label: legalStatusWord(value) }));
  readonly dates = DATES;
  readonly form = signal<StatusForm>(statusForm({ legalStatus: 'UNKNOWN', effectiveFrom: null, effectiveTo: null, publishedAt: null, adoptedAt: null, datesBasis: null }));
  readonly problems = signal<Partial<Record<StatusField, string>>>({});
  readonly general = signal<string | null>(null);
  readonly busy = signal(false);

  constructor() {
    // Every opening starts from the version's current position.
    effect(() => {
      if (!this.visible()) { return; }
      untracked(() => {
        this.form.set(statusForm(this.version()));
        this.problems.set({});
        this.general.set(null);
      });
    });
  }

  set<K extends StatusField>(field: K, value: StatusForm[K]): void {
    this.form.update((f) => ({ ...f, [field]: value }));
    if (this.problems()[field]) { this.problems.update((p) => ({ ...p, [field]: undefined })); }
  }

  async submit(): Promise<void> {
    if (this.busy()) { return; }
    const problems = statusProblems(this.form());
    this.problems.set(problems);
    this.general.set(null);
    if (Object.keys(problems).length > 0) {
      this.focusFirstProblem();
      return;
    }
    this.busy.set(true);
    try {
      await firstValueFrom(this.api.recordRuleStatus(this.version().id, toRuleStatus(this.form())));
      this.visible.set(false);
      this.recorded.emit();
    } catch (e: unknown) {
      const detail = problemDetail(e, 'The status could not be recorded.');
      const field = problemFieldOf(detail, STATUS_WORDS);
      if (field) {
        this.problems.set({ [field]: detail });
        this.focusFirstProblem();
      } else {
        this.general.set(detail);
      }
    } finally {
      this.busy.set(false);
    }
  }

  private focusFirstProblem(): void {
    const field = FIELD_ORDER.find((f) => this.problems()[f]);
    requestAnimationFrame(() => document.getElementById(`st-${field}`)?.focus());
  }
}
