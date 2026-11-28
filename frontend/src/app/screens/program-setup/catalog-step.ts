import { Component, computed, effect, inject, output, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { ButtonDirective, ButtonLabel } from 'primeng/button';
import { Skeleton } from 'primeng/skeleton';
import { firstValueFrom } from 'rxjs';
import { ApiService } from '../../core/api.service';
import { CatalogApi } from '../../core/catalog-api';
import { EvidenceManifest, Proposal, ProposedMember } from '../../core/models';
import { problemDetail } from '../../core/problem';
import { MarkShapeIcon } from '../../ui/mark-shape';
import { POLL_MS, Pending, pendingFrom, settle } from '../../ui/pending';
import {
  alreadyRecorded, catalogDocuments, decisionView, factText, groupProposals, manifestTitle, memberText, readingText,
} from './catalog-model';
import { RejectProposalDialog } from './reject-proposal';
import { SetupDocument, SetupStep, documentKindLabel } from './setup-model';
import { SetupNotice, SetupStore } from './setup-store';

/** Where the reading of one catalog document stands, from Read catalog until its job has finished. */
type Reading =
  | { readonly state: 'READING' }
  | { readonly state: 'DONE' | 'FAILED' | 'STALLED'; readonly text: string };

/** A job as the poller compares it: its status is the marker, and a finished one (DONE or FAILED) is the result. */
interface JobMarker { readonly id: string; readonly status: string; readonly error: string | null }
const finishedStatus = (job: JobMarker): string | null => (job.status === 'DONE' || job.status === 'FAILED' ? job.status : null);

/**
 * The Catalog step (UX-3, on AC-3): the program's degree plans and handbooks, each read on request into proposed facts;
 * every proposal with the quote the server verified on its page and where it stands; and what the stored documents do not
 * show yet for the approved requirements. The software proposes and a person decides each fact on its own (rule 1): there
 * is no accept-all. Administrators and reviewers read and decide; everyone else reads the lists.
 */
@Component({
  selector: 'lx-setup-catalog',
  imports: [RouterLink, ButtonDirective, ButtonLabel, Skeleton, MarkShapeIcon, RejectProposalDialog],
  templateUrl: './catalog-step.html',
  styleUrls: ['../../ui/evidence-quote.css', './steps.css', './catalog-step.css'],
})
export class CatalogStep {
  readonly store = inject(SetupStore);
  private readonly api = inject(ApiService);
  private readonly catalog = inject(CatalogApi);
  readonly announce = output<SetupNotice>();
  readonly goTo = output<SetupStep>();

  readonly fact = factText;
  readonly member = memberText;
  readonly decision = decisionView;
  readonly matched = alreadyRecorded;
  readonly entryTitle = manifestTitle;

  readonly documents = computed(() => catalogDocuments(this.store.setupDocuments()));
  readonly groups = computed(() => groupProposals(this.store.proposals() ?? []));
  /** How many proposals each document has, for its row when no reading was asked for on this visit. */
  readonly proposalCounts = computed(() => {
    const counts = new Map<string, number>();
    for (const p of this.store.proposals() ?? []) { counts.set(p.documentId, (counts.get(p.documentId) ?? 0) + 1); }
    return counts;
  });
  readonly stateNames = computed(() => new Map(this.store.targetStates().map((s) => [s.code, s.name])));

  readonly manifest = signal<EvidenceManifest | null>(null);
  readonly manifestError = signal<string | null>(null);
  /** Readings asked for on this visit, by document. */
  readonly readings = signal<Readonly<Record<string, Reading>>>({});
  /** The jobs not finished yet; the one poller runs while there is one. */
  readonly pending = signal<readonly Pending[]>([]);
  private readonly jobDocument = new Map<string, string>();
  private polling = false;
  /** Proposals with a decision on its way, and the server's sentence under a row whose decision was refused. */
  readonly deciding = signal<ReadonlySet<string>>(new Set());
  readonly errors = signal<Readonly<Record<string, string>>>({});
  readonly rejecting = signal<Proposal | null>(null);
  readonly rejectOpen = signal(false);

  constructor() {
    this.loadManifest();
    effect((onCleanup) => {
      if (this.pending().length === 0) { return; }
      const timer = setInterval(() => this.poll(), POLL_MS);
      onCleanup(() => clearInterval(timer));
    });
  }

  members(p: Proposal): readonly ProposedMember[] {
    return p.kind === 'CHOICE_GROUP' ? p.payload.members : [];
  }

  /** The document's line: its kind, pages, and how many facts it has proposed so far. */
  documentMeta(d: SetupDocument): string {
    const parts = [documentKindLabel(d.document.kind)];
    if (d.state === 'READY') { parts.push(`${d.document.pageCount} ${d.document.pageCount === 1 ? 'page' : 'pages'}`); }
    if (d.state === 'READING') { parts.push('Text still being read'); }
    if (d.state === 'FAILED') { parts.push('Not readable'); }
    const proposed = this.proposalCounts().get(d.document.id) ?? 0;
    if (proposed > 0 && !this.readings()[d.document.id]) { parts.push(`${proposed} proposed ${proposed === 1 ? 'fact' : 'facts'}`); }
    return parts.join(' · ');
  }

  isReading(documentId: string): boolean {
    return this.readings()[documentId]?.state === 'READING';
  }

  /** The states the manifest read approved rules for, then those it could not, by name. */
  manifestMeta(m: EvidenceManifest): string {
    const name = (code: string): string => this.stateNames().get(code) ?? code;
    const read = m.rules.length ? `Approved rules of ${m.rules.map((r) => name(r.jurisdiction)).join(', ')}` : '';
    const without = m.jurisdictionsWithoutRule.length ? `No approved rules for ${m.jurisdictionsWithoutRule.map(name).join(', ')}` : '';
    return [read, without].filter(Boolean).join(' · ');
  }

  async read(d: SetupDocument): Promise<void> {
    const id = d.document.id;
    if (this.isReading(id)) { return; }
    this.setReading(id, { state: 'READING' });
    try {
      const { jobId } = await firstValueFrom(this.catalog.propose(this.store.programId()!, id));
      this.jobDocument.set(jobId, id);
      this.pending.update((list) => [...list, pendingFrom(jobId, null, Date.now())]);
    } catch (e: unknown) {
      this.setReading(id, { state: 'FAILED', text: problemDetail(e, 'The document could not be read.') });
    }
  }

  async accept(p: Proposal): Promise<void> {
    if (!this.begin(p.id)) { return; }
    try {
      const decided = await this.store.decideProposal(p.id, { decision: 'ACCEPTED' });
      this.announce.emit({ summary: 'Fact accepted', detail: `${factText(decided)}${alreadyRecorded(decided) ? ': already recorded, nothing was added.' : '.'}` });
      this.focusState(p.id);
      await this.loadManifest();
    } catch (e: unknown) {
      this.errors.update((all) => ({ ...all, [p.id]: problemDetail(e, 'The fact could not be accepted.') }));
    } finally {
      this.end(p.id);
    }
  }

  reject(p: Proposal): void {
    if (this.deciding().has(p.id)) { return; }
    this.clearError(p.id);
    this.rejecting.set(p);
    this.rejectOpen.set(true);
  }

  rejected(p: Proposal): void {
    this.announce.emit({ summary: 'Fact rejected', detail: `${factText(p)}. Nothing in the program changed.` });
  }

  refused(text: string): void {
    const p = this.rejecting();
    if (p) { this.errors.update((all) => ({ ...all, [p.id]: text })); }
  }

  /** Back to the row's Reject when the dialog closed without a decision; to its state when it closed with one. */
  rejectClosed(): void {
    const p = this.rejecting();
    if (!p) { return; }
    requestAnimationFrame(() => {
      const reject = document.getElementById(`proposal-reject-${p.id}`);
      (reject ?? document.getElementById(`proposal-state-${p.id}`))?.focus();
    });
  }

  private async loadManifest(): Promise<void> {
    const programId = this.store.programId();
    if (!programId) { return; }
    try {
      this.manifest.set(await firstValueFrom(this.catalog.manifest(programId)));
      this.manifestError.set(null);
    } catch (e: unknown) {
      this.manifestError.set(problemDetail(e, 'What the documents do not show yet could not be loaded.'));
    }
  }

  private async poll(): Promise<void> {
    if (this.polling) { return; }
    this.polling = true;
    try {
      const asked = this.pending();
      const jobs: JobMarker[] = await Promise.all(asked.map((p) => firstValueFrom(this.api.jobStatus(p.id))));
      const { waiting, finished, timedOut } = settle(asked, jobs, finishedStatus, Date.now());
      // A reading asked for while this poll was out is not in `jobs`; it keeps waiting for the next tick.
      this.pending.update((now) => [...waiting, ...now.filter((p) => !asked.includes(p))]);
      for (const p of timedOut) {
        this.setReading(this.jobDocument.get(p.id)!, { state: 'STALLED', text: 'Still reading. Open this step again later to see what it found.' });
      }
      for (const p of finished) { await this.finished(jobs.find((j) => j.id === p.id)!); }
    } catch {
      // The next tick asks again, until the deadline.
    } finally {
      this.polling = false;
    }
  }

  private async finished(job: JobMarker): Promise<void> {
    const documentId = this.jobDocument.get(job.id)!;
    this.jobDocument.delete(job.id);
    if (job.status === 'FAILED') {
      this.setReading(documentId, { state: 'FAILED', text: job.error ?? 'The reading failed.' });
      return;
    }
    const counts = await firstValueFrom(this.catalog.readingCounts(documentId, job.id)).catch(() => null);
    const text = readingText(counts);
    try {
      await this.store.refreshProposals();
    } catch (e: unknown) {
      this.store.error.set(problemDetail(e, 'The proposals could not be loaded.'));
    }
    this.setReading(documentId, { state: 'DONE', text });
    const filename = this.documents().find((d) => d.document.id === documentId)?.document.filename ?? 'The document';
    this.announce.emit({ summary: 'Catalog read', detail: `${filename}: ${text.charAt(0).toLowerCase()}${text.slice(1)}.` });
  }

  private setReading(documentId: string, reading: Reading): void {
    this.readings.update((all) => ({ ...all, [documentId]: reading }));
  }

  private begin(id: string): boolean {
    if (this.deciding().has(id)) { return false; }
    this.clearError(id);
    this.deciding.update((s) => new Set([...s, id]));
    return true;
  }

  private end(id: string): void {
    this.deciding.update((s) => new Set([...s].filter((x) => x !== id)));
  }

  private clearError(id: string): void {
    this.errors.update((all) => Object.fromEntries(Object.entries(all).filter(([key]) => key !== id)));
  }

  /** The decided row's buttons are gone; the focus goes to the words that now say where it stands. */
  private focusState(id: string): void {
    requestAnimationFrame(() => document.getElementById(`proposal-state-${id}`)?.focus());
  }
}
