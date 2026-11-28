import { DatePipe } from '@angular/common';
import { Component, computed, inject, input } from '@angular/core';
import { ApiService } from '../../core/api.service';
import { QueuedObservation } from '../../core/models';

/**
 * The changes a rule's page showed while a draft waited for review (RG-1), kept behind it: a hairline list, oldest
 * first, each with when it was observed, its hash prefix in Plex Mono and a link to the stored text. Nothing shows when
 * there are none.
 *   <lx-change-queue [observations]="v.queuedObservations" />
 */
@Component({
  selector: 'lx-change-queue',
  imports: [DatePipe],
  template: `
    @if (ordered().length > 0) {
      <section class="lx-queue" aria-labelledby="queue-heading" data-testid="change-queue">
        <h3 id="queue-heading" class="lx-queue-title">Changes kept behind this draft</h3>
        <ol class="lx-queue-list">
          @for (o of ordered(); track o.checkId) {
            <li class="lx-queue-row">
              <time class="lx-queue-time" [attr.datetime]="o.observedAt">Observed {{ o.observedAt | date: 'yyyy-MM-dd HH:mm' }}</time>
              <span class="lx-mono" [attr.title]="o.contentHash">{{ o.contentHash.slice(0, 12) }}</span>
              <a class="lx-queue-link" [href]="fileUrl(o.documentId)" target="_blank" rel="noopener noreferrer">Stored text<span class="lx-sr-only">, observed {{ o.observedAt | date: 'yyyy-MM-dd HH:mm' }} (opens in a new tab)</span></a>
            </li>
          }
        </ol>
      </section>
    }
  `,
  styles: `
    :host { display: block; }
    .lx-queue { margin-bottom: 24px; }
    .lx-queue-title { margin-bottom: 8px; font-size: 12px; line-height: 16px; font-weight: 500; letter-spacing: 0.01em; color: var(--p-lx-ink-2); }
    .lx-queue-list { list-style: none; padding: 0; border-top: 1px solid var(--p-lx-line); }
    .lx-queue-row {
      display: flex; flex-wrap: wrap; align-items: center; gap: 4px 24px; min-height: 40px; padding: 8px 0; box-sizing: border-box;
      border-bottom: 1px solid var(--p-lx-line); font-size: 13px; line-height: 20px;
    }
    .lx-queue-time { font-variant-numeric: tabular-nums; }
    .lx-queue-link { margin-left: auto; font-weight: 500; }
  `,
})
export class ChangeQueue {
  private readonly api = inject(ApiService);
  readonly observations = input.required<readonly QueuedObservation[]>();
  readonly ordered = computed(() => [...this.observations()].sort((a, b) => a.observedAt.localeCompare(b.observedAt)));

  fileUrl(documentId: string): string {
    return this.api.documentFileUrl(documentId);
  }
}
