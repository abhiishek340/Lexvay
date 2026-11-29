import { NgTemplateOutlet } from '@angular/common';
import { Component, input } from '@angular/core';
import { NotAssessedRequirement } from '../core/models';

let nextId = 0;

/**
 * The requirements of a rule version that a determination does not assess (LAW-3): what a program's documents cannot show,
 * such as a condition after the degree. Each is listed with its scope in words and the citation a person gave for it, so
 * nobody reads the determination as covering it. Nothing is drawn when there are none. On the report it is a section; in
 * Review's narrow list column it is a disclosure that stays closed until it is asked for.
 *   <lx-not-assessed [items]="view.notAssessed" />      <lx-not-assessed [items]="view.notAssessed" [collapsible]="true" />
 */
@Component({
  selector: 'lx-not-assessed',
  imports: [NgTemplateOutlet],
  template: `
    <ng-template #list>
      <ul class="lx-na-list">
        @for (n of items(); track n.jurisdiction + n.ref) {
          <li class="lx-na-item">
            <p class="lx-na-head"><span class="lx-na-ref">{{ n.ref }}</span><span class="lx-na-name">{{ n.title }}</span></p>
            <p class="lx-meta">{{ n.scopeLabel }}</p>
            <p class="lx-na-text">{{ n.text }}</p>
            <p class="lx-meta">Basis: {{ n.scopeBasis }}</p>
          </li>
        }
      </ul>
    </ng-template>
    @if (items().length > 0) {
      @if (collapsible()) {
        <details class="lx-na" data-testid="not-assessed">
          <summary><span class="lx-na-title">{{ title }}</span><span class="lx-meta lx-na-count">{{ items().length }}</span></summary>
          <p class="lx-meta lx-na-note">{{ note }}</p>
          <ng-container [ngTemplateOutlet]="list" />
        </details>
      } @else {
        <section class="lx-na" [attr.aria-labelledby]="headingId" data-testid="not-assessed">
          <h3 [id]="headingId">{{ title }}</h3>
          <p class="lx-meta lx-na-note">{{ note }}</p>
          <ng-container [ngTemplateOutlet]="list" />
        </section>
      }
    }
  `,
  styles: `
    :host { display: block; }
    h3 { margin: 0 0 4px; font-size: 15px; line-height: 24px; font-weight: 600; letter-spacing: -0.004em; }
    .lx-na-title { font-weight: 500; }
    summary { display: flex; align-items: baseline; gap: 8px; cursor: pointer; padding: 8px 0; }
    summary:focus-visible { outline: 2px solid var(--lx-accent); outline-offset: 2px; }
    .lx-na-note { margin: 4px 0 12px; max-width: 60ch; }
    .lx-na-list { list-style: none; margin: 0; padding: 0; }
    .lx-na-item { padding: 12px 0; border-top: 1px solid var(--lx-line); display: flex; flex-direction: column; gap: 4px; }
    .lx-na-head { display: flex; gap: 12px; align-items: baseline; }
    .lx-na-ref { color: var(--lx-ink-2); font-weight: 500; font-variant-numeric: tabular-nums; }
    .lx-na-name { font-weight: 500; }
    .lx-na-text { font-family: var(--lx-font-serif); font-size: 16px; line-height: 26px; max-width: 60ch; }
  `,
})
export class NotAssessed {
  readonly items = input.required<readonly NotAssessedRequirement[]>();
  readonly collapsible = input(false);
  readonly title = 'Not assessed by this determination';
  readonly note = 'A program\'s curriculum documents cannot show these, so no evidence was sought for them and this determination says nothing about them.';
  readonly headingId = `not-assessed-${nextId++}`;
}
