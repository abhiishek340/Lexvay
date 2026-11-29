import { Component, effect, inject, model, output, signal, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Dialog } from 'primeng/dialog';
import { Select } from 'primeng/select';
import { SelectButton } from 'primeng/selectbutton';
import { firstValueFrom } from 'rxjs';
import { CurriculumNotice } from '../../ui/curriculum-notice';
import { AcademicSourcesApi } from '../../core/academic-sources-api';
import { AcademicSourceKind } from '../../core/models';
import { problemDetail } from '../../core/problem';
import { problemFieldOf } from '../../core/problem-field';
import { ACADEMIC_WORDS, AcademicField, AcademicProblems, AcademicSourceForm, academicProblems, emptyAcademicForm, toNewAcademicSource } from './academic-forms';
import { KIND_LABEL, SCHEDULES } from './academic-view';
import { Message } from '../../ui/message';

/** The order fields are checked in, which is also the order focus goes to the first one with a problem. */
const FIELD_ORDER: AcademicField[] = ['label', 'dropPath', 'host', 'port', 'user', 'remoteDirectory', 'hostKeyFingerprint', 'privateKeyEnv'];

/**
 * "Add source": registers where an institution leaves its export (POST /academic-sources, ADMIN). A drop folder names a
 * folder under the server's drop root; an SFTP source names the account, the pinned host key and the server's variable
 * that holds the key file's path. Nothing is read until a sync runs.
 */
@Component({
  selector: 'lx-add-academic-source',
  imports: [FormsModule, Dialog, Message, Select, SelectButton, CurriculumNotice],
  template: `
    <p-dialog header="Add source" [visible]="visible()" (visibleChange)="visible.set($event)" (onHide)="closed.emit()" [modal]="true" [draggable]="false"
              [resizable]="false" [style]="{ width: '34rem', maxWidth: 'calc(100vw - 32px)' }" appendTo="body" closeAriaLabel="Cancel adding a source">
      @let f = form();
      @let p = problems();
      <form id="add-academic-source-form" class="lx-form" (ngSubmit)="submit()" novalidate>
        @if (general(); as g) { <lx-message severity="error" data-testid="add-source-error">{{ g }}</lx-message> }
        <lx-curriculum-notice />
        <div class="lx-field">
          <label for="acs-label" class="lx-field-label">Label</label>
          <input class="lx-input" id="acs-label" [ngModel]="f.label" [ngModelOptions]="{ standalone: true }" (ngModelChange)="set('label', $event)"
                 [attr.aria-invalid]="!!p.label || null" [attr.aria-describedby]="p.label ? 'acs-label-error' : null" />
          @if (p.label; as e) { <lx-message id="acs-label-error" severity="error" size="small">{{ e }}</lx-message> }
        </div>
        <div class="lx-field">
          <span id="acs-kind-label" class="lx-field-label">Kind</span>
          <p-selectbutton [options]="kinds" optionLabel="label" optionValue="value" [allowEmpty]="false" [ngModel]="f.kind" [ngModelOptions]="{ standalone: true }"
                          (ngModelChange)="set('kind', $event)" ariaLabelledBy="acs-kind-label" class="lx-kind" />
        </div>

        @if (f.kind === 'DROP_FOLDER') {
          <div class="lx-field">
            <label for="acs-dropPath" class="lx-field-label">Folder</label>
            <input id="acs-dropPath" class="lx-input lx-mono-input" [ngModel]="f.dropPath" [ngModelOptions]="{ standalone: true }" (ngModelChange)="set('dropPath', $event)"
                   [attr.aria-invalid]="!!p.dropPath || null" [attr.aria-describedby]="p.dropPath ? 'acs-dropPath-hint acs-dropPath-error' : 'acs-dropPath-hint'"
                   spellcheck="false" autocomplete="off" />
            <p class="lx-meta" id="acs-dropPath-hint">A folder under the server’s drop root, such as registrar/nightly.</p>
            @if (p.dropPath; as e) { <lx-message id="acs-dropPath-error" severity="error" size="small">{{ e }}</lx-message> }
          </div>
        } @else {
          <div class="lx-field-row lx-host-row">
            <div class="lx-field">
              <label for="acs-host" class="lx-field-label">Host</label>
              <input id="acs-host" class="lx-input lx-mono-input" [ngModel]="f.host" [ngModelOptions]="{ standalone: true }" (ngModelChange)="set('host', $event)"
                     [attr.aria-invalid]="!!p.host || null" [attr.aria-describedby]="p.host ? 'acs-host-error' : null" spellcheck="false" autocomplete="off" />
              @if (p.host; as e) { <lx-message id="acs-host-error" severity="error" size="small">{{ e }}</lx-message> }
            </div>
            <div class="lx-field">
              <label for="acs-port" class="lx-field-label">Port</label>
              <input id="acs-port" class="lx-input lx-mono-input" inputmode="numeric" [ngModel]="f.port" [ngModelOptions]="{ standalone: true }" (ngModelChange)="set('port', $event)"
                     [attr.aria-invalid]="!!p.port || null" [attr.aria-describedby]="p.port ? 'acs-port-error' : null" autocomplete="off" />
              @if (p.port; as e) { <lx-message id="acs-port-error" severity="error" size="small">{{ e }}</lx-message> }
            </div>
          </div>
          <div class="lx-field-row lx-even">
            <div class="lx-field">
              <label for="acs-user" class="lx-field-label">User</label>
              <input id="acs-user" class="lx-input lx-mono-input" [ngModel]="f.user" [ngModelOptions]="{ standalone: true }" (ngModelChange)="set('user', $event)"
                     [attr.aria-invalid]="!!p.user || null" [attr.aria-describedby]="p.user ? 'acs-user-error' : null" spellcheck="false" autocomplete="off" />
              @if (p.user; as e) { <lx-message id="acs-user-error" severity="error" size="small">{{ e }}</lx-message> }
            </div>
            <div class="lx-field">
              <label for="acs-remoteDirectory" class="lx-field-label">Directory</label>
              <input id="acs-remoteDirectory" class="lx-input lx-mono-input" [ngModel]="f.remoteDirectory" [ngModelOptions]="{ standalone: true }"
                     (ngModelChange)="set('remoteDirectory', $event)" [attr.aria-invalid]="!!p.remoteDirectory || null" [attr.aria-describedby]="p.remoteDirectory ? 'acs-remoteDirectory-error' : null"
                     spellcheck="false" autocomplete="off" />
              @if (p.remoteDirectory; as e) { <lx-message id="acs-remoteDirectory-error" severity="error" size="small">{{ e }}</lx-message> }
            </div>
          </div>
          <div class="lx-field">
            <label for="acs-hostKeyFingerprint" class="lx-field-label">Host key fingerprint</label>
            <input id="acs-hostKeyFingerprint" class="lx-input lx-mono-input" [ngModel]="f.hostKeyFingerprint" [ngModelOptions]="{ standalone: true }"
                   (ngModelChange)="set('hostKeyFingerprint', $event)" [attr.aria-invalid]="!!p.hostKeyFingerprint || null"
                   [attr.aria-describedby]="p.hostKeyFingerprint ? 'acs-fingerprint-hint acs-fingerprint-error' : 'acs-fingerprint-hint'"
                   spellcheck="false" autocomplete="off" />
            <p class="lx-meta" id="acs-fingerprint-hint">Compare with <code class="lx-mono">ssh-keygen -l</code></p>
            @if (p.hostKeyFingerprint; as e) { <lx-message id="acs-fingerprint-error" severity="error" size="small">{{ e }}</lx-message> }
          </div>
          <div class="lx-field">
            <label for="acs-privateKeyEnv" class="lx-field-label">Key reference</label>
            <input id="acs-privateKeyEnv" class="lx-input lx-mono-input" [ngModel]="f.privateKeyEnv" [ngModelOptions]="{ standalone: true }"
                   (ngModelChange)="set('privateKeyEnv', $event)" [attr.aria-invalid]="!!p.privateKeyEnv || null"
                   [attr.aria-describedby]="p.privateKeyEnv ? 'acs-key-hint acs-privateKeyEnv-error' : 'acs-key-hint'"
                   spellcheck="false" autocomplete="off" />
            <p class="lx-meta" id="acs-key-hint">The server variable that points at the key file. The key stays there.</p>
            @if (p.privateKeyEnv; as e) { <lx-message id="acs-privateKeyEnv-error" severity="error" size="small">{{ e }}</lx-message> }
          </div>
        }

        <div class="lx-field">
          <span id="acs-schedule-label" class="lx-field-label">Schedule</span>
          <p-select inputId="acs-schedule" ariaLabelledBy="acs-schedule-label" [options]="schedules" optionLabel="label" optionValue="minutes"
                    [ngModel]="f.scheduleMinutes" [ngModelOptions]="{ standalone: true }" (ngModelChange)="set('scheduleMinutes', $event)" appendTo="body" [fluid]="true" />
        </div>
      </form>
      <ng-template #footer>
        <button class="lx-btn lx-btn-outlined" type="button" (click)="visible.set(false)">Cancel</button>
        <button class="lx-btn" type="submit" form="add-academic-source-form" [disabled]="busy()" [attr.aria-busy]="busy()">Add source</button>
      </ng-template>
    </p-dialog>
  `,
  styleUrl: '../../ui/form-dialog.css',
  styles: `
    /* Host and port stay side by side at every width (form-dialog.css stacks its rows under 640 px). */
    .lx-form .lx-field-row.lx-host-row { grid-template-columns: minmax(0, 1fr) minmax(0, 6rem); }
    .lx-mono-input { font-family: var(--lx-font-mono); font-size: 12px; }
    .lx-meta code { font-size: 12px; color: var(--p-lx-ink); }
  `,
})
export class AddAcademicSourceDialog {
  private readonly api = inject(AcademicSourcesApi);

  readonly visible = model(false);
  readonly created = output<string>();
  readonly closed = output<void>();

  readonly kinds: { label: string; value: AcademicSourceKind }[] = [
    { label: KIND_LABEL.DROP_FOLDER, value: 'DROP_FOLDER' }, { label: KIND_LABEL.SFTP, value: 'SFTP' },
  ];
  readonly schedules = [...SCHEDULES];
  readonly form = signal<AcademicSourceForm>(emptyAcademicForm());
  readonly problems = signal<AcademicProblems>({});
  readonly general = signal<string | null>(null);
  readonly busy = signal(false);

  constructor() {
    // Every opening starts afresh.
    effect(() => {
      if (!this.visible()) { return; }
      untracked(() => {
        this.form.set(emptyAcademicForm());
        this.problems.set({});
        this.general.set(null);
      });
    });
  }

  set<K extends AcademicField>(field: K, value: AcademicSourceForm[K]): void {
    this.form.update((f) => ({ ...f, [field]: value }));
    if (field === 'kind') { this.problems.set({ label: this.problems().label }); } else if (this.problems()[field]) { this.problems.update((p) => ({ ...p, [field]: undefined })); }
  }

  async submit(): Promise<void> {
    if (this.busy()) { return; }
    const problems = academicProblems(this.form());
    this.problems.set(problems);
    this.general.set(null);
    if (Object.keys(problems).length > 0) {
      this.focusFirstProblem();
      return;
    }
    this.busy.set(true);
    try {
      const source = await firstValueFrom(this.api.create(toNewAcademicSource(this.form())));
      this.visible.set(false);
      this.created.emit(source.id);
    } catch (e: unknown) {
      const detail = problemDetail(e, 'The source could not be added.');
      const field = problemFieldOf(detail, ACADEMIC_WORDS[this.form().kind]);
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
    requestAnimationFrame(() => document.getElementById(`acs-${field}`)?.focus());
  }
}
