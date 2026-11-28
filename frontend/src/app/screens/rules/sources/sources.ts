import { DatePipe } from '@angular/common';
import { Component, DestroyRef, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { NgIcon } from '@ng-icons/core';
import { phosphorCaretDown, phosphorCopy } from '@ng-icons/phosphor-icons/regular';
import { MessageService } from 'primeng/api';
import { ButtonDirective, ButtonLabel } from 'primeng/button';
import { Message } from 'primeng/message';
import { Skeleton } from 'primeng/skeleton';
import { TabPanel, TabPanels, Tabs } from 'primeng/tabs';
import { firstValueFrom } from 'rxjs';
import { ApiService } from '../../../core/api.service';
import { RuleSourcesApi } from '../../../core/rule-sources-api';
import { RuleSourceCheck, RuleSourceView, UserSummary } from '../../../core/models';
import { problemDetail } from '../../../core/problem';
import { ProgramContext } from '../../../core/program-context';
import { SessionService } from '../../../core/session.service';
import { registerComponentTokens } from '../../../theme/component-tokens';
import { Help, HelpTerm } from '../../../ui/help';
import { POLL_MS, Pending } from '../../../ui/pending';
import { StateTab, StateTabs } from '../../../ui/state-tabs';
import { StatusMark } from '../../../ui/status-mark';
import { RulesViews } from '../rules-views';
import { AddSourceDialog } from './add-source';
import { GovernanceDialog } from './governance-dialog';
import { SOURCES_TOKENS } from './sources-theme';
import {
  ACCESS_LABEL, AUTHORITY_LABEL, OutcomeWords, SourceGroup, checkOffered, checkRecorded, groupSources, healthView, hostOf,
  intervalLabel, lastCheckText, nextCheckText, outcomeSentence, outcomeWords, pendingCheck, settleChecks, sourceActions, sourceStates,
} from './source-view';

/** The icons the Sources view shows beyond SHELL_ICONS, provided by its route (sources.routes.ts). */
export const SOURCES_ICONS = { phosphorCaretDown, phosphorCopy };

const HELP: readonly HelpTerm[] = [
  { term: 'Source', definition: "A board's page the monitor reads for changes to a state's rules. A change becomes a draft rule version for a reviewer." },
  { term: 'Health', definition: 'How well the monitor keeps an eye on the page. It says nothing about the law: a stale source means the rules may be out of date.' },
  { term: 'Access', definition: 'Whether a person reviewed the terms and robots.txt and permitted fetching. Only permitted sources are read on a schedule.' },
  { term: 'Allowed hosts and paths', definition: 'Where a fetch may go, redirects included. Expected identifiers are words the page must contain.' },
];

/** The checks one expansion shows. */
const HISTORY_LIMIT = 20;

/** "All states" is the tab value that shows every group. */
const ALL = 'ALL';

type History = { readonly checks: readonly RuleSourceCheck[] } | { readonly error: string } | 'loading';

/**
 * Rules · Sources (UX-1): the pages the monitor reads, by state, with how well each is watched, when it was last and is
 * next read, and, expanded, how it is governed and what its last checks found. Reviewers and administrators check a
 * source now and add one; administrators pause it and edit its governance.
 */
@Component({
  selector: 'lx-sources',
  imports: [DatePipe, RouterLink, NgIcon, ButtonDirective, ButtonLabel, Message, Skeleton, TabPanel, TabPanels, Tabs, Help, StateTabs, StatusMark,
    RulesViews, AddSourceDialog, GovernanceDialog],
  templateUrl: './sources.html',
  styleUrls: ['../../../ui/disclosure.css', './sources.css'],
})
export class Sources {
  private readonly api = inject(ApiService);
  private readonly sourcesApi = inject(RuleSourcesApi);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly toast = inject(MessageService);
  private readonly session = inject(SessionService);
  readonly context = inject(ProgramContext);

  readonly programId = input.required<string>();
  /** `?state=CO`: the overview's "Source stale" opens the view on its state. */
  readonly state = input<string>();

  readonly help = HELP;
  readonly authority = AUTHORITY_LABEL;
  readonly access = ACCESS_LABEL;
  readonly health = healthView;
  readonly host = hostOf;
  readonly interval = intervalLabel;
  readonly offered = checkOffered;
  readonly sentence = outcomeSentence;

  readonly sources = signal<RuleSourceView[] | null>(null);
  readonly error = signal<string | null>(null);
  readonly users = signal<UserSummary[]>([]);
  readonly message = signal<string | null>(null);
  readonly now = signal(Date.now());
  readonly expanded = signal<ReadonlySet<string>>(new Set());
  readonly histories = signal<Readonly<Record<string, History>>>({});
  /** An action on a source that failed, said in the source's detail. */
  readonly rowErrors = signal<Readonly<Record<string, string>>>({});
  /** Checks asked for and not yet recorded; the poller runs while there is one. */
  readonly pending = signal<readonly Pending[]>([]);
  /** Checks the poller gave up waiting for: the row says "Still checking" and offers Refresh. */
  readonly stalled = signal<readonly Pending[]>([]);
  /** The source just added fades in once. */
  readonly added = signal<string | null>(null);
  readonly addOpen = signal(false);
  readonly governed = signal<RuleSourceView | null>(null);

  readonly actions = computed(() => sourceActions(this.session.user()?.role ?? null));
  readonly ready = computed(() => this.context.ready() && this.sources() !== null);
  private readonly targets = computed(() => this.context.program()?.jurisdictions ?? []);
  readonly codes = computed(() => sourceStates(this.sources() ?? [], this.targets()));
  readonly selected = computed(() => {
    const code = this.state();
    return code && this.codes().includes(code) ? code : ALL;
  });
  readonly tabs = computed<StateTab[]>(() => {
    const all = this.sources() ?? [];
    const tab = (code: string, name: string, count: number): StateTab =>
      ({ code, name, progress: { value: count, total: null, label: `${count} ${count === 1 ? 'source' : 'sources'}` } });
    return [tab(ALL, 'All states', all.length),
      ...this.codes().map((code) => tab(code, this.context.jurisdictionName(code), all.filter((s) => s.jurisdiction === code).length))];
  });
  readonly tabValues = computed(() => [ALL, ...this.codes()]);
  readonly groups = computed<SourceGroup[]>(() => {
    const groups = groupSources(this.sources() ?? [], this.targets(), (code) => this.context.jurisdictionName(code));
    return this.selected() === ALL ? groups : groups.filter((g) => g.code === this.selected());
  });
  readonly selectedName = computed(() => (this.selected() === ALL ? null : this.context.jurisdictionName(this.selected())));
  /** The meta line: how many sources, and how many are not current. */
  readonly meta = computed(() => {
    const all = this.sources() ?? [];
    const attention = all.filter((s) => s.health !== 'HEALTHY').length;
    return `${all.length} ${all.length === 1 ? 'source' : 'sources'}${attention ? ` · ${attention} not current` : ''}`;
  });
  private readonly owners = computed(() => new Map(this.users().map((u) => [u.id, u.displayName])));

  constructor() {
    registerComponentTokens(SOURCES_TOKENS);
    effect(() => {
      const id = this.programId();
      untracked(() => this.context.ensure(id));
    });
    this.load();
    firstValueFrom(this.api.users()).then((users) => this.users.set(users), () => this.users.set([]));

    // One poller for the screen: it runs while a requested check is not recorded, every POLL_MS, and stops on destroy.
    effect((onCleanup) => {
      if (this.pending().length === 0) { return; }
      const timer = setInterval(() => this.poll(), POLL_MS);
      onCleanup(() => clearInterval(timer));
    });
    // Relative times move on while the screen is open.
    const clock = setInterval(() => this.now.set(Date.now()), 60_000);
    inject(DestroyRef).onDestroy(() => clearInterval(clock));
  }

  select(code: string | number | undefined): void {
    if (typeof code === 'string' && code !== this.selected()) {
      this.router.navigate([], { relativeTo: this.route, queryParams: { state: code === ALL ? null : code }, replaceUrl: true });
    }
  }

  ownerName(id: string | null): string {
    return id ? (this.owners().get(id) ?? 'A former user') : 'No owner';
  }

  lastCheck(source: RuleSourceView): string {
    return lastCheckText(source.lastCheckedAt, this.now());
  }

  nextCheck(source: RuleSourceView): string {
    return nextCheckText(source, this.now());
  }

  isOpen(id: string): boolean {
    return this.expanded().has(id);
  }

  checking(id: string): boolean {
    return this.pending().some((p) => p.id === id);
  }

  stalledCheck(id: string): boolean {
    return this.stalled().some((p) => p.id === id);
  }

  checksOf(id: string): readonly RuleSourceCheck[] | null {
    const h = this.histories()[id];
    return h && h !== 'loading' && 'checks' in h ? h.checks : null;
  }

  historyError(id: string): string | null {
    const h = this.histories()[id];
    return h && h !== 'loading' && 'error' in h ? h.error : null;
  }

  words(check: Pick<RuleSourceCheck, 'outcome' | 'detail'>): OutcomeWords {
    return outcomeWords(check.outcome, check.detail);
  }

  /** Expanding a row reads its last checks once; collapsing forgets them, so the next expansion is current. */
  toggle(id: string): void {
    const open = new Set(this.expanded());
    if (open.delete(id)) {
      this.expanded.set(open);
      return;
    }
    open.add(id);
    this.expanded.set(open);
    this.loadHistory(id);
  }

  async checkNow(source: RuleSourceView): Promise<void> {
    if (this.checking(source.id)) { return; }
    this.clearRowError(source.id);
    this.stalled.update((list) => list.filter((p) => p.id !== source.id));
    try {
      await firstValueFrom(this.sourcesApi.check(source.id));
      this.pending.update((list) => [...list, pendingCheck(source, Date.now())]);
      this.say(`Checking ${source.label}.`);
    } catch (e: unknown) {
      this.setRowError(source.id, problemDetail(e, 'The check could not be started.'));
    }
  }

  /** Pause and Resume change the row at once and put it back, with the reason, if the server refuses. */
  async setActive(source: RuleSourceView, active: boolean): Promise<void> {
    this.clearRowError(source.id);
    this.patch(source.id, { active });
    try {
      await firstValueFrom(this.sourcesApi.setActive(source.id, active));
      this.say(`${source.label} ${active ? 'resumed' : 'paused'}.`);
    } catch (e: unknown) {
      this.patch(source.id, { active: !active });
      this.setRowError(source.id, problemDetail(e, active ? 'The source could not be resumed.' : 'The source could not be paused.'));
    }
  }

  editGovernance(source: RuleSourceView): void {
    this.governed.set(source);
  }

  /** The dialog has closed: focus goes back to the button that opened it. */
  governanceClosed(id: string): void {
    this.governed.set(null);
    requestAnimationFrame(() => document.getElementById(`governance-${id}`)?.focus());
  }

  async governanceSaved(source: RuleSourceView): Promise<void> {
    this.say(`Governance of ${source.label} saved.`, true);
    await this.load();
  }

  addClosed(): void {
    requestAnimationFrame(() => document.getElementById('add-source')?.focus());
  }

  /** A new source's first check is queued with it, so the poller waits for that one too. */
  async sourceAdded(id: string): Promise<void> {
    await this.load();
    const source = this.sources()?.find((s) => s.id === id);
    this.added.set(id);
    if (source) {
      if (this.selected() !== ALL && this.selected() !== source.jurisdiction) { this.select(source.jurisdiction); }
      this.pending.update((list) => [...list, pendingCheck(source, Date.now())]);
      this.say(`${source.label} added. Its first check is running.`, true);
    }
  }

  async copy(hash: string): Promise<void> {
    try {
      await navigator.clipboard.writeText(hash);
      this.say('Content hash copied.', true);
    } catch {
      this.say('The content hash could not be copied.', true, 'error');
    }
  }

  /** "Still checking": read the list again, and stop saying so once the check is there. */
  async refresh(id: string): Promise<void> {
    await this.load();
    const sources = this.sources() ?? [];
    const done = this.stalled().filter((p) => p.id === id && checkRecorded(p, sources));
    if (done.length > 0) {
      this.stalled.update((list) => list.filter((p) => p.id !== id));
      this.finished(id);
    }
  }

  async load(): Promise<void> {
    try {
      this.sources.set(await firstValueFrom(this.sourcesApi.list()));
      this.now.set(Date.now());
      this.error.set(null);
    } catch (e: unknown) {
      this.error.set(problemDetail(e, 'The rule sources could not be loaded.'));
    }
  }

  private async poll(): Promise<void> {
    let sources: RuleSourceView[];
    try {
      sources = await firstValueFrom(this.sourcesApi.list());
    } catch {
      return; // The next tick tries again, until the deadline.
    }
    this.sources.set(sources);
    const now = Date.now();
    this.now.set(now);
    const { waiting, finished, timedOut } = settleChecks(this.pending(), sources, now);
    this.pending.set(waiting);
    if (timedOut.length > 0) { this.stalled.update((list) => [...list, ...timedOut]); }
    for (const p of finished) { this.finished(p.id); }
  }

  /** A requested check is recorded: say what it found, and show it in the history if that is open. */
  private finished(id: string): void {
    const source = this.sources()?.find((s) => s.id === id);
    if (source?.latestCheck) { this.say(`${source.label}: ${outcomeSentence(this.words(source.latestCheck))}.`); }
    if (this.isOpen(id)) { this.loadHistory(id); }
  }

  private async loadHistory(id: string): Promise<void> {
    this.histories.update((h) => ({ ...h, [id]: 'loading' }));
    try {
      const checks = await firstValueFrom(this.sourcesApi.checks(id, HISTORY_LIMIT));
      this.histories.update((h) => ({ ...h, [id]: { checks } }));
    } catch (e: unknown) {
      this.histories.update((h) => ({ ...h, [id]: { error: problemDetail(e, 'The check history could not be loaded.') } }));
    }
  }

  private patch(id: string, change: Partial<RuleSourceView>): void {
    this.sources.update((list) => list?.map((s) => (s.id === id ? { ...s, ...change } : s)) ?? null);
  }

  private setRowError(id: string, text: string): void {
    this.rowErrors.update((e) => ({ ...e, [id]: text }));
  }

  private clearRowError(id: string): void {
    this.rowErrors.update((e) => Object.fromEntries(Object.entries(e).filter(([key]) => key !== id)));
  }

  /** The live region always; a toast too for what happened out of the person's sight. */
  private say(text: string, toast = false, severity: 'success' | 'error' = 'success'): void {
    this.message.set(text);
    if (toast) { this.toast.add({ severity, summary: text }); }
  }
}
