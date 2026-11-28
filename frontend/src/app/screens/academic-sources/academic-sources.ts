import { DatePipe } from '@angular/common';
import { Component, DestroyRef, computed, effect, inject, signal } from '@angular/core';
import { NgIcon } from '@ng-icons/core';
import { phosphorCaretDown } from '@ng-icons/phosphor-icons/regular';
import { MessageService } from 'primeng/api';
import { ButtonDirective, ButtonLabel } from 'primeng/button';
import { Message } from 'primeng/message';
import { Skeleton } from 'primeng/skeleton';
import { firstValueFrom } from 'rxjs';
import { AcademicSourcesApi } from '../../core/academic-sources-api';
import { AcademicSourceView, AcademicSync } from '../../core/models';
import { problemDetail } from '../../core/problem';
import { SessionService } from '../../core/session.service';
import { registerComponentTokens } from '../../theme/component-tokens';
import { Help, HelpTerm } from '../../ui/help';
import { POLL_MS, Pending, pendingFrom, recorded, settle } from '../../ui/pending';
import { ago } from '../../ui/relative-time';
import { StatusMark } from '../../ui/status-mark';
import { ACADEMIC_TOKENS } from './academic-theme';
import {
  KIND_LABEL, MODE_LABEL, academicActions, healthView, lastAttemptAt, nextSyncText, scheduleLabel, scheduleText, sftpAddress, syncCountsText, syncOutcomeText,
} from './academic-view';
import { AddAcademicSourceDialog } from './add-academic-source';

/** The icons the view shows beyond SHELL_ICONS, provided by its route (academic-sources.routes.ts). */
export const ACADEMIC_ICONS = { phosphorCaretDown };

const HELP: readonly HelpTerm[] = [
  { term: 'Academic source', definition: 'Where the university leaves its catalog export: a folder under the server’s drop root, or a read-only SFTP account.' },
  { term: 'Health', definition: 'Whether exports arrive and apply. Stale means no successful sync within twice the schedule. It says nothing about the programs.' },
  { term: 'Checkpoint', definition: 'The last export applied completely. A failed sync leaves it where it was, and the next sync tries again.' },
  { term: 'Withdrawn', definition: 'A record an export removed. Nothing is deleted: it stays visible in Program setup, and new assessments leave it out.' },
  { term: 'Key reference', definition: 'The server’s environment variable that holds an SFTP key file’s path. The key never passes through the browser.' },
];

/** The syncs one expansion shows. */
const HISTORY_LIMIT = 20;

type History = { readonly syncs: readonly AcademicSync[] } | { readonly error: string } | 'loading';

/**
 * Academic sources (UX-2): where the university's catalog exports come from, how often they run, whether they arrive,
 * and, expanded, how each is reached and what its last syncs created, left unchanged and withdrew. Every signed-in role
 * reads it; only administrators add a source, sync it now, pause and resume it.
 */
@Component({
  selector: 'lx-academic-sources',
  imports: [DatePipe, NgIcon, ButtonDirective, ButtonLabel, Message, Skeleton, Help, StatusMark, AddAcademicSourceDialog],
  templateUrl: './academic-sources.html',
  styleUrls: ['../../ui/disclosure.css', './academic-sources.css'],
})
export class AcademicSources {
  private readonly api = inject(AcademicSourcesApi);
  private readonly toast = inject(MessageService);
  private readonly session = inject(SessionService);

  readonly help = HELP;
  readonly kind = KIND_LABEL;
  readonly mode = MODE_LABEL;
  readonly address = sftpAddress;
  readonly schedule = scheduleText;
  readonly every = scheduleLabel;
  readonly counts = syncCountsText;

  readonly sources = signal<AcademicSourceView[] | null>(null);
  readonly error = signal<string | null>(null);
  readonly message = signal<string | null>(null);
  readonly now = signal(Date.now());
  readonly expanded = signal<ReadonlySet<string>>(new Set());
  readonly histories = signal<Readonly<Record<string, History>>>({});
  /** An action on a source that failed, said in the source's detail. */
  readonly rowErrors = signal<Readonly<Record<string, string>>>({});
  /** Syncs asked for and not yet recorded; the poller runs while there is one. */
  readonly pending = signal<readonly Pending[]>([]);
  /** Syncs the poller gave up waiting for: the row says "Still syncing" and offers Refresh. */
  readonly stalled = signal<readonly Pending[]>([]);
  readonly added = signal<string | null>(null);
  readonly addOpen = signal(false);

  readonly actions = computed(() => academicActions(this.session.user()?.role ?? null));
  /** The meta line: how many sources, and how many are not current. */
  readonly meta = computed(() => {
    const all = this.sources() ?? [];
    const attention = all.filter((s) => this.health(s).health !== 'CURRENT').length;
    return `${all.length} ${all.length === 1 ? 'source' : 'sources'}${attention ? ` · ${attention} not current` : ''}`;
  });

  constructor() {
    registerComponentTokens(ACADEMIC_TOKENS);
    this.load();
    // One poller for the screen: it runs while a requested sync is not recorded, every POLL_MS, and stops on destroy.
    effect((onCleanup) => {
      if (this.pending().length === 0) { return; }
      const timer = setInterval(() => this.poll(), POLL_MS);
      onCleanup(() => clearInterval(timer));
    });
    // Relative times and health move on while the screen is open.
    const clock = setInterval(() => this.now.set(Date.now()), 60_000);
    inject(DestroyRef).onDestroy(() => clearInterval(clock));
  }

  health(source: AcademicSourceView): ReturnType<typeof healthView> {
    return healthView(source, this.now());
  }

  when(at: string | null): string {
    return at ? ago(at, this.now()) : 'Never';
  }

  nextSync(source: AcademicSourceView): string {
    return nextSyncText(source, this.now());
  }

  isOpen(id: string): boolean {
    return this.expanded().has(id);
  }

  syncing(id: string): boolean {
    return this.pending().some((p) => p.id === id);
  }

  stalledSync(id: string): boolean {
    return this.stalled().some((p) => p.id === id);
  }

  syncsOf(id: string): readonly AcademicSync[] | null {
    const h = this.histories()[id];
    return h && h !== 'loading' && 'syncs' in h ? h.syncs : null;
  }

  historyError(id: string): string | null {
    const h = this.histories()[id];
    return h && h !== 'loading' && 'error' in h ? h.error : null;
  }

  /** Expanding a row reads its syncs once; collapsing forgets them, so the next expansion is current. */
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

  async syncNow(source: AcademicSourceView): Promise<void> {
    if (this.syncing(source.id)) { return; }
    this.clearRowError(source.id);
    this.stalled.update((list) => list.filter((p) => p.id !== source.id));
    try {
      await firstValueFrom(this.api.sync(source.id));
      this.pending.update((list) => [...list, pendingFrom(source.id, lastAttemptAt(source), Date.now())]);
      this.say(`Syncing ${source.label}.`);
    } catch (e: unknown) {
      this.setRowError(source.id, problemDetail(e, 'The sync could not be started.'));
    }
  }

  /** Pause and Resume change the row at once and put it back, with the reason, if the server refuses. */
  async setActive(source: AcademicSourceView, active: boolean): Promise<void> {
    this.clearRowError(source.id);
    this.patch(source.id, { active });
    try {
      await firstValueFrom(this.api.update(source.id, active, source.scheduleMinutes));
      this.say(`${source.label} ${active ? 'resumed' : 'paused'}.`);
    } catch (e: unknown) {
      this.patch(source.id, { active: !active });
      this.setRowError(source.id, problemDetail(e, active ? 'The source could not be resumed.' : 'The source could not be paused.'));
    }
  }

  addClosed(): void {
    requestAnimationFrame(() => document.getElementById('add-academic-source')?.focus());
  }

  /** The new source fades in and takes the focus, so Sync now is one key press away. */
  async sourceAdded(id: string): Promise<void> {
    await this.load();
    const source = this.sources()?.find((s) => s.id === id);
    this.added.set(id);
    if (source) {
      this.say(`${source.label} added. Nothing is read until it syncs.`, true);
      requestAnimationFrame(() => document.getElementById(`academic-disclose-${id}`)?.focus());
    }
  }

  /** "Still syncing": read the list again, and stop saying so once the attempt is there. */
  async refresh(id: string): Promise<void> {
    await this.load();
    const sources = this.sources() ?? [];
    if (this.stalled().some((p) => p.id === id && recorded(p, sources, lastAttemptAt))) {
      this.stalled.update((list) => list.filter((p) => p.id !== id));
      this.finished(id);
    }
  }

  async load(): Promise<void> {
    try {
      this.sources.set(await firstValueFrom(this.api.list()));
      this.now.set(Date.now());
      this.error.set(null);
    } catch (e: unknown) {
      this.error.set(problemDetail(e, 'The academic sources could not be loaded.'));
    }
  }

  private async poll(): Promise<void> {
    let sources: AcademicSourceView[];
    try {
      sources = await firstValueFrom(this.api.list());
    } catch {
      return; // The next tick tries again, until the deadline.
    }
    this.sources.set(sources);
    const now = Date.now();
    this.now.set(now);
    const { waiting, finished, timedOut } = settle(this.pending(), sources, lastAttemptAt, now);
    this.pending.set(waiting);
    if (timedOut.length > 0) { this.stalled.update((list) => [...list, ...timedOut]); }
    for (const p of finished) { this.finished(p.id); }
  }

  /** A requested sync is recorded: say how it ended, and show it in the history if that is open. */
  private finished(id: string): void {
    const source = this.sources()?.find((s) => s.id === id);
    if (source) { this.say(syncOutcomeText(source)); }
    if (this.isOpen(id)) { this.loadHistory(id); }
  }

  private async loadHistory(id: string): Promise<void> {
    this.histories.update((h) => ({ ...h, [id]: 'loading' }));
    try {
      const syncs = await firstValueFrom(this.api.syncs(id, HISTORY_LIMIT));
      this.histories.update((h) => ({ ...h, [id]: { syncs } }));
    } catch (e: unknown) {
      this.histories.update((h) => ({ ...h, [id]: { error: problemDetail(e, 'The sync history could not be loaded.') } }));
    }
  }

  private patch(id: string, change: Partial<AcademicSourceView>): void {
    this.sources.update((list) => list?.map((s) => (s.id === id ? { ...s, ...change } : s)) ?? null);
  }

  private setRowError(id: string, text: string): void {
    this.rowErrors.update((e) => ({ ...e, [id]: text }));
  }

  private clearRowError(id: string): void {
    this.rowErrors.update((e) => Object.fromEntries(Object.entries(e).filter(([key]) => key !== id)));
  }

  /** The live region always; a toast too for what happened out of the person's sight. */
  private say(text: string, toast = false): void {
    this.message.set(text);
    if (toast) { this.toast.add({ severity: 'success', summary: text }); }
  }
}
