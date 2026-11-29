import { createGlobalPositionStrategy } from '@angular/cdk/overlay';
import { Component, Injector, TemplateRef, effect, inject, input, output, untracked, viewChild } from '@angular/core';
import { NgIcon, provideIcons } from '@ng-icons/core';
import { CLOSE_ICONS } from './dialog';
import { ModalOverlay } from './modal';

/**
 * A modal overlay sheet at the right of the window (DESIGN.md "Overlays", D-742): CDK Dialog positioned right, floating
 * 12 px inside the window with the overlay radius and elevation, fading in and rising 4 px over 150 ms like every overlay,
 * named by its Section-type heading, which takes focus when it opens so the focus trap starts at the top.
 *   <lx-sheet heading="Provide evidence" headingId="answer-heading" [open]="open()" (closed)="close()" size="wide">…</lx-sheet>
 * `closed` asks the owner to close it (Escape, the close button); the owner sets `open` to false. The owner may move
 * focus itself when it closes it (D-265); otherwise focus returns to where it was. A dialog opened above it (the viewer's
 * range dialog) takes Escape alone. `size`: `wide` is 70 % of the window (a document beside a form), `narrow` 40 rem;
 * under 1024 px both fill the window.
 */
@Component({
  selector: 'lx-sheet',
  imports: [NgIcon],
  viewProviders: [provideIcons(CLOSE_ICONS)],
  template: `
    <ng-template #panel>
      <div class="lx-sheet">
        <div class="lx-sheet-header">
          <h2 [id]="headingId()" class="lx-sheet-heading" tabindex="-1">{{ heading() }}</h2>
          <button type="button" class="lx-sheet-close" [attr.aria-label]="closeLabel()" (click)="closed.emit()">
            <ng-icon name="phosphorX" size="16" aria-hidden="true" />
          </button>
        </div>
        <div class="lx-sheet-body"><ng-content /></div>
      </div>
    </ng-template>
  `,
  styles: `
    .lx-sheet {
      box-sizing: border-box; display: flex; flex-direction: column; width: 100%; height: 100%;
      background: var(--lx-surface); color: var(--lx-ink); border-radius: var(--lx-r-overlay); box-shadow: var(--lx-overlay); line-height: 20px;
    }
    .lx-sheet-header { display: flex; align-items: center; justify-content: space-between; flex-shrink: 0; padding: 24px 24px 16px; }
    .lx-sheet-heading { font-size: 15px; line-height: 24px; font-weight: 600; letter-spacing: -0.004em; overflow-wrap: anywhere; }
    .lx-sheet-heading:focus { outline: none; }
    .lx-sheet-heading:focus-visible { outline: 2px solid var(--lx-accent); outline-offset: 4px; }
    .lx-sheet-close {
      flex: none; display: inline-flex; align-items: center; justify-content: center; width: 32px; height: 32px; padding: 0;
      border: 1px solid transparent; border-radius: var(--lx-r-control); background: transparent; color: var(--lx-ink); cursor: pointer;
      transition: background-color var(--lx-t-fast) var(--lx-ease);
    }
    .lx-sheet-close:hover { background: var(--lx-sunken); }
    .lx-sheet-body { flex-grow: 1; overflow-y: auto; padding: 0 24px 24px; }
    @media (max-width: 1023.98px) { .lx-sheet { border-radius: 0; } }
  `,
})
export class Sheet {
  private readonly injector = inject(Injector);
  readonly heading = input.required<string>();
  /** Unique on the page: the heading's id, which names the dialog. */
  readonly headingId = input.required<string>();
  readonly open = input(false);
  readonly size = input<'wide' | 'narrow'>('wide');
  readonly closeLabel = input('Close');
  readonly closed = output<void>();

  private readonly panel = viewChild.required<TemplateRef<unknown>>('panel');

  private readonly overlay = new ModalOverlay({
    template: () => this.panel(),
    spec: () => ({
      role: 'dialog',
      labelledBy: this.headingId(),
      label: null,
      describedBy: null,
      autoFocus: 'first-heading',
      position: createGlobalPositionStrategy(this.injector).top('0').right('0'),
      paneClass: ['lx-sheet-pane', `lx-sheet-pane-${this.size()}`],
      dismissable: true,
    }),
    dismiss: () => this.closed.emit(),
  });

  constructor() {
    effect(() => {
      const open = this.open();
      untracked(() => this.overlay.sync(open));
    });
  }
}
