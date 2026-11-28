import { Component, computed, effect, inject, input, model, output, signal, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ButtonDirective, ButtonLabel } from 'primeng/button';
import { Dialog } from 'primeng/dialog';
import { InputText } from 'primeng/inputtext';
import { Message } from 'primeng/message';
import { Select } from 'primeng/select';
import { firstValueFrom } from 'rxjs';
import { RuleSourcesApi } from '../../../core/rule-sources-api';
import { problemDetail } from '../../../core/problem';
import { problemFieldOf } from '../../../core/problem-field';
import { ProgramContext } from '../../../core/program-context';
import { Problems, SOURCE_WORDS, SourceField, SourceForm, emptySourceForm, sourceProblems, toNewRuleSource } from './source-forms';
import { INTERVALS } from './source-view';

/** The order fields are checked in, which is also the order focus goes to the first one with a problem. */
const FIELD_ORDER: SourceField[] = ['jurisdictionCode', 'licenseType', 'label', 'url', 'checkIntervalHours'];

/**
 * "Add source": registers a board's page to monitor (POST /rule-sources). The server accepts the address only if it
 * resolves to a public host, starts the source on its own host with access not reviewed, and queues its first check.
 */
@Component({
  selector: 'lx-add-source',
  imports: [FormsModule, ButtonDirective, ButtonLabel, Dialog, InputText, Message, Select],
  template: `
    <p-dialog header="Add source" [visible]="visible()" (visibleChange)="visible.set($event)" (onHide)="closed.emit()" [modal]="true" [draggable]="false"
              [resizable]="false" [style]="{ width: '34rem', maxWidth: 'calc(100vw - 32px)' }" appendTo="body" closeAriaLabel="Cancel adding a source">
      @let f = form();
      @let p = problems();
      <form id="add-source-form" class="lx-form" (ngSubmit)="submit()" novalidate>
        @if (general(); as g) { <p-message severity="error" data-testid="add-source-error">{{ g }}</p-message> }
        <div class="lx-field-row lx-even">
          <div class="lx-field">
            <span id="src-jurisdictionCode-label" class="lx-field-label">State</span>
            <p-select inputId="src-jurisdictionCode" ariaLabelledBy="src-jurisdictionCode-label" [options]="states()" optionLabel="label" optionValue="code"
                      [filter]="true" filterBy="label" placeholder="Choose a state" [ngModel]="f.jurisdictionCode" [ngModelOptions]="{ standalone: true }"
                      (ngModelChange)="set('jurisdictionCode', $event)" [invalid]="!!p.jurisdictionCode" appendTo="body" [fluid]="true" />
            @if (p.jurisdictionCode; as e) { <p-message severity="error" size="small" variant="simple">{{ e }}</p-message> }
          </div>
          <div class="lx-field">
            <label for="src-licenseType" class="lx-field-label">License type</label>
            <input pInputText id="src-licenseType" [ngModel]="f.licenseType" [ngModelOptions]="{ standalone: true }" (ngModelChange)="set('licenseType', $event)"
                   [invalid]="!!p.licenseType" [attr.aria-describedby]="p.licenseType ? 'src-licenseType-error' : null" [fluid]="true" />
            @if (p.licenseType; as e) { <p-message id="src-licenseType-error" severity="error" size="small" variant="simple">{{ e }}</p-message> }
          </div>
        </div>
        <div class="lx-field">
          <label for="src-label" class="lx-field-label">Label</label>
          <input pInputText id="src-label" [ngModel]="f.label" [ngModelOptions]="{ standalone: true }" (ngModelChange)="set('label', $event)"
                 [invalid]="!!p.label" [attr.aria-describedby]="p.label ? 'src-label-error' : null" [fluid]="true" />
          @if (p.label; as e) { <p-message id="src-label-error" severity="error" size="small" variant="simple">{{ e }}</p-message> }
        </div>
        <div class="lx-field">
          <label for="src-url" class="lx-field-label">Page address</label>
          <input pInputText id="src-url" type="url" [ngModel]="f.url" [ngModelOptions]="{ standalone: true }" (ngModelChange)="set('url', $event)"
                 [invalid]="!!p.url" [attr.aria-describedby]="p.url ? 'src-url-hint src-url-error' : 'src-url-hint'" placeholder="https://" [fluid]="true" />
          <p class="lx-meta" id="src-url-hint">Allowed hosts start as this page’s host.</p>
          @if (p.url; as e) { <p-message id="src-url-error" severity="error" size="small" variant="simple">{{ e }}</p-message> }
        </div>
        <div class="lx-field">
          <span id="src-interval-label" class="lx-field-label">Interval</span>
          <p-select inputId="src-checkIntervalHours" ariaLabelledBy="src-interval-label" [options]="intervals" optionLabel="label" optionValue="hours"
                    [ngModel]="f.checkIntervalHours" [ngModelOptions]="{ standalone: true }" (ngModelChange)="set('checkIntervalHours', $event)"
                    appendTo="body" [fluid]="true" />
        </div>
      </form>
      <ng-template #footer>
        <button pButton type="button" severity="secondary" [outlined]="true" (click)="visible.set(false)"><span pButtonLabel>Cancel</span></button>
        <button pButton type="submit" form="add-source-form" [disabled]="busy()" [loading]="busy()"><span pButtonLabel>Add source</span></button>
      </ng-template>
    </p-dialog>
  `,
  styleUrl: '../../../ui/form-dialog.css',
})
export class AddSourceDialog {
  private readonly api = inject(RuleSourcesApi);
  private readonly context = inject(ProgramContext);

  readonly visible = model(false);
  /** The state the view shows, chosen in advance; null on All states. */
  readonly state = input<string | null>(null);
  readonly created = output<string>();
  readonly closed = output<void>();

  readonly intervals = [...INTERVALS];
  readonly form = signal<SourceForm>(emptySourceForm(null, ''));
  readonly problems = signal<Problems<SourceField>>({});
  readonly general = signal<string | null>(null);
  readonly busy = signal(false);
  readonly states = computed(() => this.context.jurisdictions().map((j) => ({ code: j.code, label: `${j.name} (${j.code})` })));

  constructor() {
    // Every opening starts afresh, on the view's state and the program's license type.
    effect(() => {
      if (!this.visible()) { return; }
      untracked(() => {
        this.form.set(emptySourceForm(this.state(), this.context.program()?.licenseType ?? ''));
        this.problems.set({});
        this.general.set(null);
      });
    });
  }

  set<K extends SourceField>(field: K, value: SourceForm[K]): void {
    this.form.update((f) => ({ ...f, [field]: value }));
    if (this.problems()[field]) { this.problems.update((p) => ({ ...p, [field]: undefined })); }
  }

  async submit(): Promise<void> {
    if (this.busy()) { return; }
    const problems = sourceProblems(this.form());
    this.problems.set(problems);
    this.general.set(null);
    if (Object.keys(problems).length > 0) {
      this.focusFirstProblem();
      return;
    }
    this.busy.set(true);
    try {
      const result = await firstValueFrom(this.api.create(toNewRuleSource(this.form())));
      this.visible.set(false);
      this.created.emit(result.id);
    } catch (e: unknown) {
      const detail = problemDetail(e, 'The source could not be added.');
      const field = problemFieldOf(detail, SOURCE_WORDS);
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
    requestAnimationFrame(() => document.getElementById(`src-${field}`)?.focus());
  }
}
