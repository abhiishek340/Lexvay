import { Component, OnInit, computed, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ButtonDirective, ButtonLabel } from 'primeng/button';
import { Dialog } from 'primeng/dialog';
import { Message } from 'primeng/message';
import { Select } from 'primeng/select';
import { Textarea } from 'primeng/textarea';
import { firstValueFrom } from 'rxjs';
import { RuleSourcesApi } from '../../../core/rule-sources-api';
import { AccessStatus, Account, AuthorityClass, RuleSourceView, UserSummary } from '../../../core/models';
import { problemDetail } from '../../../core/problem';
import { problemFieldOf } from '../../../core/problem-field';
import { GOVERNANCE_WORDS, GovernanceField, GovernanceForm, Problems, governanceForm, governanceProblems, toGovernance } from './source-forms';
import { ACCESS_LABEL, AUTHORITY_LABEL } from './source-view';

const FIELD_ORDER: GovernanceField[] = ['authorityClass', 'allowedHosts', 'allowedPathPrefixes', 'expectedIdentifiers', 'accessStatus', 'accessNote', 'ownerUserId'];

/**
 * "Edit governance" (ADMIN): the whole governance of a source, replaced at once (PUT /rule-sources/{id}/governance). Each
 * list is a textarea with one entry per line. The dialog exists while it is open; the screen returns focus to the
 * button that opened it.
 */
@Component({
  selector: 'lx-governance-dialog',
  imports: [FormsModule, ButtonDirective, ButtonLabel, Dialog, Message, Select, Textarea],
  template: `
    <p-dialog [header]="'Governance of ' + source().label" [visible]="visible()" (visibleChange)="visible.set($event)" (onHide)="closed.emit()" [modal]="true"
              [draggable]="false" [resizable]="false" [style]="{ width: '38rem', maxWidth: 'calc(100vw - 32px)' }" appendTo="body" closeAriaLabel="Cancel editing governance">
      @let f = form();
      @let p = problems();
      <form id="governance-form" class="lx-form" (ngSubmit)="submit()" novalidate>
        @if (general(); as g) { <p-message severity="error" data-testid="governance-error">{{ g }}</p-message> }
        <div class="lx-field-row lx-even">
          <div class="lx-field">
            <span id="gov-authorityClass-label" class="lx-field-label">Class</span>
            <p-select inputId="gov-authorityClass" ariaLabelledBy="gov-authorityClass-label" [options]="classes" optionLabel="label" optionValue="value"
                      [ngModel]="f.authorityClass" [ngModelOptions]="{ standalone: true }" (ngModelChange)="set('authorityClass', $event)" appendTo="body" [fluid]="true" />
          </div>
          <div class="lx-field">
            <span id="gov-accessStatus-label" class="lx-field-label">Access</span>
            <p-select inputId="gov-accessStatus" ariaLabelledBy="gov-accessStatus-label" [options]="accesses" optionLabel="label" optionValue="value"
                      [ngModel]="f.accessStatus" [ngModelOptions]="{ standalone: true }" (ngModelChange)="set('accessStatus', $event)" appendTo="body" [fluid]="true" />
          </div>
        </div>
        <div class="lx-field">
          <label for="gov-accessNote" class="lx-field-label">Access note <span class="lx-muted">(optional)</span></label>
          <textarea pTextarea id="gov-accessNote" rows="2" [ngModel]="f.accessNote" [ngModelOptions]="{ standalone: true }" (ngModelChange)="set('accessNote', $event)"
                    [invalid]="!!p.accessNote" [attr.aria-describedby]="p.accessNote ? 'gov-accessNote-error' : null" [fluid]="true"></textarea>
          @if (p.accessNote; as e) { <p-message id="gov-accessNote-error" severity="error" size="small" variant="simple">{{ e }}</p-message> }
        </div>
        @for (list of lists; track list.field) {
          <div class="lx-field">
            <label [for]="'gov-' + list.field" class="lx-field-label">{{ list.label }}@if (list.optional) { <span class="lx-muted"> (optional)</span> }</label>
            <textarea pTextarea [id]="'gov-' + list.field" rows="3" [ngModel]="f[list.field]" [ngModelOptions]="{ standalone: true }"
                      (ngModelChange)="set(list.field, $event)" [invalid]="!!p[list.field]" [fluid]="true"
                      [attr.aria-describedby]="'gov-' + list.field + '-hint' + (p[list.field] ? ' gov-' + list.field + '-error' : '')"></textarea>
            <p class="lx-meta" [id]="'gov-' + list.field + '-hint'">{{ list.hint }}</p>
            @if (p[list.field]; as e) { <p-message [id]="'gov-' + list.field + '-error'" severity="error" size="small" variant="simple">{{ e }}</p-message> }
          </div>
        }
        <div class="lx-field">
          <span id="gov-ownerUserId-label" class="lx-field-label">Owner <span class="lx-muted">(optional)</span></span>
          <p-select inputId="gov-ownerUserId" ariaLabelledBy="gov-ownerUserId-label" [options]="owners()" optionLabel="displayName" optionValue="id"
                    [showClear]="true" placeholder="No owner" [ngModel]="f.ownerUserId" [ngModelOptions]="{ standalone: true }"
                    (ngModelChange)="set('ownerUserId', $event ?? null)" [invalid]="!!p.ownerUserId" appendTo="body" [fluid]="true" />
          @if (p.ownerUserId; as e) { <p-message severity="error" size="small" variant="simple">{{ e }}</p-message> }
        </div>
      </form>
      <ng-template #footer>
        <button pButton type="button" severity="secondary" [outlined]="true" (click)="visible.set(false)"><span pButtonLabel>Cancel</span></button>
        <button pButton type="submit" form="governance-form" [disabled]="busy()" [loading]="busy()"><span pButtonLabel>Save governance</span></button>
      </ng-template>
    </p-dialog>
  `,
  styleUrl: '../../../ui/form-dialog.css',
})
export class GovernanceDialog implements OnInit {
  private readonly api = inject(RuleSourcesApi);

  readonly source = input.required<RuleSourceView>();
  /** GET /users; an administrator's copy says which accounts are active. */
  readonly users = input.required<readonly (UserSummary | Account)[]>();
  readonly saved = output<void>();
  readonly closed = output<void>();

  readonly visible = signal(true);
  readonly classes = (Object.keys(AUTHORITY_LABEL) as AuthorityClass[]).map((value) => ({ value, label: AUTHORITY_LABEL[value] }));
  readonly accesses = (Object.keys(ACCESS_LABEL) as AccessStatus[]).map((value) => ({ value, label: ACCESS_LABEL[value] }));
  readonly lists: readonly { field: 'allowedHosts' | 'allowedPathPrefixes' | 'expectedIdentifiers'; label: string; hint: string; optional: boolean }[] = [
    { field: 'allowedHosts', label: 'Allowed hosts', hint: 'One host per line, without https:// or a path.', optional: false },
    { field: 'allowedPathPrefixes', label: 'Allowed paths', hint: 'One path per line, from /. Empty allows any path on these hosts.', optional: true },
    { field: 'expectedIdentifiers', label: 'Expected identifiers', hint: 'One per line: words the page must contain, such as a rule number.', optional: true },
  ];
  /** Owners are the organisation's active people; an owner who left stays chosen until someone changes it. */
  readonly owners = computed(() => this.users().filter((u) => !('active' in u) || u.active || u.id === this.form().ownerUserId));
  readonly form = signal<GovernanceForm>({ authorityClass: 'OTHER', allowedHosts: '', allowedPathPrefixes: '', expectedIdentifiers: '', accessStatus: 'UNREVIEWED', accessNote: '', ownerUserId: null });
  readonly problems = signal<Problems<GovernanceField>>({});
  readonly general = signal<string | null>(null);
  readonly busy = signal(false);

  ngOnInit(): void {
    this.form.set(governanceForm(this.source().governance));
  }

  set<K extends GovernanceField>(field: K, value: GovernanceForm[K]): void {
    this.form.update((f) => ({ ...f, [field]: value }));
    if (this.problems()[field]) { this.problems.update((p) => ({ ...p, [field]: undefined })); }
  }

  async submit(): Promise<void> {
    if (this.busy()) { return; }
    const problems = governanceProblems(this.form());
    this.problems.set(problems);
    this.general.set(null);
    if (Object.keys(problems).length > 0) {
      this.focusFirstProblem();
      return;
    }
    this.busy.set(true);
    try {
      await firstValueFrom(this.api.setGovernance(this.source().id, toGovernance(this.form())));
      this.saved.emit();
      this.visible.set(false);
    } catch (e: unknown) {
      const detail = problemDetail(e, 'The governance could not be saved.');
      const field = problemFieldOf(detail, GOVERNANCE_WORDS);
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
    requestAnimationFrame(() => document.getElementById(`gov-${field}`)?.focus());
  }
}
