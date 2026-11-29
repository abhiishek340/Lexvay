import { DatePipe } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { NgIcon } from '@ng-icons/core';
import { phosphorCopy } from '@ng-icons/phosphor-icons/regular';
import { MessageService } from 'primeng/api';
import { ButtonDirective, ButtonLabel } from 'primeng/button';
import { Message } from 'primeng/message';
import { Select } from 'primeng/select';
import { TableModule } from 'primeng/table';
import { Tab, TabList, TabPanel, TabPanels, Tabs } from 'primeng/tabs';
import { ToggleSwitch } from 'primeng/toggleswitch';
import { firstValueFrom } from 'rxjs';
import { ApiService } from '../../core/api.service';
import { OUTCOME_LABEL, STATUS_LABEL, lawNoLongerInForce } from '../../core/labels';
import { DeterminationLists, Jurisdiction, Outcome, Program, RegisterFilter, RegisterRow } from '../../core/models';
import { problemDetail } from '../../core/problem';
import { ProgramContext } from '../../core/program-context';
import { NO_FILTER, registerCsvUrl } from '../../core/register';
import { SessionService } from '../../core/session.service';
import { registerComponentTokens } from '../../theme/component-tokens';
import { Help, HelpTerm } from '../../ui/help';
import { Label } from '../../ui/label';
import { Seal } from '../../ui/seal';
import { SkeletonRows } from '../../ui/skeleton-rows';
import { REGISTER_TOKENS } from './register-theme';
import { DISCLOSURE_NOTE, disclosureSections } from './register-view';

type TabId = 'register' | 'by-program';

const OUTCOMES: Outcome[] = ['MEETS', 'DOES_NOT_MEET', 'NOT_DETERMINED'];
/** The icons the register shows beyond SHELL_ICONS, provided by its route (register.routes.ts). */
export const REGISTER_ICONS = { phosphorCopy };

/** An outcome's words take its colour where it has one; the words always say it. */
const OUTCOME_TONE: Record<Outcome, string> = { MEETS: 'lx-found', DOES_NOT_MEET: 'lx-missing', NOT_DETERMINED: '' };

const HELP: readonly HelpTerm[] = [
  { term: 'Register', definition: 'Every signed determination in this institution, exactly as it was signed, with the rule and course versions it names.' },
  { term: 'By program', definition: DISCLOSURE_NOTE },
];

/**
 * The tenant-wide record of signed determinations (F8): the register of every signature with the versions it names,
 * and per program the three lists of 34 CFR 668.43. It shows what people signed and never infers an outcome.
 */
@Component({
  selector: 'lx-register',
  imports: [DatePipe, FormsModule, RouterLink, NgIcon, ButtonDirective, ButtonLabel, Message, Select, TableModule,
    Tab, TabList, TabPanel, TabPanels, Tabs, ToggleSwitch, Help, Label, Seal, SkeletonRows],
  templateUrl: './register.html',
  styleUrl: './register.css',
})
export class Register {
  private readonly api = inject(ApiService);
  private readonly router = inject(Router);
  private readonly toast = inject(MessageService);
  private readonly context = inject(ProgramContext);
  readonly session = inject(SessionService);

  readonly outcomeOptions = OUTCOMES.map((value) => ({ value, label: OUTCOME_LABEL[value] }));
  readonly disclosureNote = DISCLOSURE_NOTE;
  readonly help = HELP;

  readonly tab = signal<TabId>('register');
  readonly programs = signal<Program[] | null>(null);
  private readonly jurisdictions = signal<Jurisdiction[]>([]);
  readonly error = signal<string | null>(null);

  readonly filter = signal<RegisterFilter>(NO_FILTER);
  readonly rows = signal<RegisterRow[] | null>(null);
  readonly rowsError = signal<string | null>(null);
  readonly loadedAt = signal<Date | null>(null);
  /** How many rows last arrived: the count stays in place while a new filter loads. */
  readonly shownCount = signal<number | null>(null);
  /** The title row's meta line: "1 signed determination", for the filters on screen. */
  readonly countLine = computed(() => {
    const n = this.shownCount();
    return n === null ? '' : `${n} signed ${n === 1 ? 'determination' : 'determinations'}`;
  });
  readonly filtered = computed(() => {
    const f = this.filter();
    return f.programId !== null || f.jurisdiction !== null || f.outcome !== null || f.includeReopened;
  });
  private request = 0;

  readonly listsProgramId = signal<string | null>(null);
  readonly lists = signal<DeterminationLists | null>(null);
  readonly listsError = signal<string | null>(null);

  readonly csvUrl = computed(() => registerCsvUrl(this.filter()));
  readonly sections = computed(() => {
    const lists = this.lists();
    return lists ? disclosureSections(lists) : [];
  });
  readonly programOptions = computed(() => (this.programs() ?? []).map((p) => ({ value: p.id, label: `${p.name}, ${p.catalogYear}` })));
  /** Every jurisdiction some program targets, by code, named. */
  readonly jurisdictionOptions = computed(() => {
    const names = new Map(this.jurisdictions().map((j) => [j.code, j.name]));
    const codes = [...new Set((this.programs() ?? []).flatMap((p) => p.jurisdictions))].sort();
    return codes.map((code) => ({ value: code, label: `${names.get(code) ?? code} (${code})` }));
  });

  /** The print header names what is printed: the program of the open list, or the register's program filter. */
  readonly printProgram = computed(() => {
    if (this.tab() === 'by-program') {
      return this.lists()?.program.name ?? '';
    }
    const id = this.filter().programId;
    return id ? (this.programs()?.find((p) => p.id === id)?.name ?? '') : 'All programs';
  });
  readonly printGeneratedAt = computed(() => (this.tab() === 'by-program' ? this.lists()?.generatedAt ?? null : this.loadedAt()));

  constructor() {
    registerComponentTokens(REGISTER_TOKENS);
    Promise.all([firstValueFrom(this.api.programs()), firstValueFrom(this.api.jurisdictions())])
      .then(([programs, jurisdictions]) => {
        this.jurisdictions.set(jurisdictions);
        this.programs.set(programs);
        const current = this.context.program()?.id;
        const first = programs.find((p) => p.id === current) ?? programs[0];
        if (first) { this.selectListsProgram(first.id); }
      })
      .catch((e: unknown) => this.error.set(problemDetail(e, 'The programs could not be loaded.')));
    this.loadRows();
  }

  /** A row's outcome in words, in its colour where it has one. */
  outcomeOf(row: RegisterRow): { label: string; tone: string } {
    return { label: OUTCOME_LABEL[row.outcome], tone: OUTCOME_TONE[row.outcome] };
  }

  /** The quiet line under a reopened row when its law stopped being in force; null otherwise. */
  lawNoLongerInForce(row: RegisterRow): string | null {
    return lawNoLongerInForce(row.ruleNoLongerInForce);
  }

  statusOf(row: RegisterRow): string {
    return STATUS_LABEL[row.status];
  }

  selectTab(value: string | number | undefined): void {
    this.tab.set(value === 'by-program' ? 'by-program' : 'register');
  }

  setFilter(patch: Partial<RegisterFilter>): void {
    this.filter.update((f) => ({ ...f, ...patch }));
    this.loadRows();
  }

  clearFilters(): void {
    this.filter.set(NO_FILTER);
    this.loadRows();
  }

  private async loadRows(): Promise<void> {
    const request = ++this.request;
    this.rows.set(null);
    this.rowsError.set(null);
    try {
      const rows = await firstValueFrom(this.api.register(this.filter()));
      if (request === this.request) {
        this.rows.set(rows);
        this.shownCount.set(rows.length);
        this.loadedAt.set(new Date());
      }
    } catch (e: unknown) {
      if (request === this.request) { this.rowsError.set(problemDetail(e, 'The register could not be loaded.')); }
    }
  }

  async selectListsProgram(programId: string): Promise<void> {
    this.listsProgramId.set(programId);
    this.lists.set(null);
    this.listsError.set(null);
    try {
      const lists = await firstValueFrom(this.api.determinationLists(programId));
      if (this.listsProgramId() === programId) { this.lists.set(lists); }
    } catch (e: unknown) {
      this.listsError.set(problemDetail(e, 'The lists for this program could not be loaded.'));
    }
  }

  open(row: RegisterRow): void {
    this.router.navigate(['/programs', row.programId, 'report'], { queryParams: { jurisdiction: row.jurisdictionCode } });
  }

  async copy(hash: string, event: Event): Promise<void> {
    event.stopPropagation();
    try {
      await navigator.clipboard.writeText(hash);
      this.toast.add({ severity: 'success', summary: 'Copied', detail: 'The full versions hash is on the clipboard.' });
    } catch {
      this.toast.add({ severity: 'error', summary: 'The versions hash could not be copied', detail: 'Select it in the evidence report instead.' });
    }
  }

  print(): void {
    window.print();
  }
}
