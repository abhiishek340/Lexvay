import { Component, input } from '@angular/core';
import { RouterLink } from '@angular/router';

/**
 * The Rules workspace's two views, Versions and Sources, as an underlined text row under the title (the tab row's
 * look, as links: each view has its own address). The current one is ink over a 2 px ink bar and `aria-current`; the
 * row's own edge is the hairline the view's content starts on.
 *   <lx-rules-views [programId]="programId()" current="sources" />
 */
@Component({
  selector: 'lx-rules-views',
  imports: [RouterLink],
  template: `
    <nav class="lx-views" aria-label="Rules views">
      <a class="lx-view" [routerLink]="['/programs', programId(), 'rules']" [attr.aria-current]="current() === 'versions' ? 'page' : null">Versions</a>
      <a class="lx-view" [routerLink]="['/programs', programId(), 'rules', 'sources']" [attr.aria-current]="current() === 'sources' ? 'page' : null">Sources</a>
    </nav>
  `,
  styles: `
    :host { display: block; }
    .lx-views { display: flex; gap: 24px; }
    .lx-view {
      display: inline-flex; align-items: center; height: 40px; box-sizing: border-box; border-bottom: 2px solid transparent; margin-bottom: -1px;
      font-size: 13px; line-height: 20px; font-weight: 500; color: var(--p-lx-ink-2); text-decoration: none;
      transition: color var(--lx-t-fast) var(--lx-ease), border-color var(--lx-t-fast) var(--lx-ease);
    }
    .lx-view:hover { color: var(--p-lx-ink); text-decoration: none; }
    .lx-view[aria-current='page'] { color: var(--p-lx-ink); border-bottom-color: var(--p-lx-ink); }
    .lx-view:focus-visible { outline: 2px solid var(--p-lx-accent); outline-offset: 2px; border-radius: 2px; }
  `,
})
export class RulesViews {
  readonly programId = input.required<string>();
  readonly current = input.required<'versions' | 'sources'>();
}
