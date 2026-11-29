import { InteractivityChecker } from '@angular/cdk/a11y';
import { createGlobalPositionStrategy } from '@angular/cdk/overlay';
import { NgTemplateOutlet } from '@angular/common';
import { Component, Directive, Injector, TemplateRef, contentChild, effect, inject, input, model, output, untracked, viewChild } from '@angular/core';
import { NgIcon, provideIcons } from '@ng-icons/core';
import { phosphorX } from '@ng-icons/phosphor-icons/regular';
import { ModalOverlay } from './modal';
import { firstTabbable } from './motion';

let nextId = 0;

/** The close button's icon, which the dialog and the sheet register for themselves. */
export const CLOSE_ICONS = { phosphorX };

/** The dialog's footer: `<ng-template lxDialogFooter>…buttons…</ng-template>`, drawn under the body's hairline. */
@Directive({ selector: 'ng-template[lxDialogFooter]' })
export class LxDialogFooter {
  readonly template = inject<TemplateRef<unknown>>(TemplateRef);
}

/**
 * A modal dialog (DESIGN.md "Overlays", D-740): CDK Dialog with `aria-modal`, named by its Section-type title, centred
 * (or near the top) on the overlay elevation with an 8 px radius. The body scrolls in its own region and the footer sits
 * under a hairline, so on a short window (400 px) the buttons never seem to lie over the last field (UX-2, D-676).
 *   <lx-dialog header="Add source" [(visible)]="open" closeLabel="Cancel adding a source" width="34rem" (hidden)="reset()">
 *     …body…
 *     <ng-template lxDialogFooter>…buttons…</ng-template>
 *   </lx-dialog>
 * The body is projected as it is in a PrimeNG Dialog: created with the host, shown while open. Opening focuses the first
 * control of the body, else of the footer, else the close button (the order PrimeNG's Dialog used); closing returns focus
 * to where it was. A click on the backdrop closes it only when `dismissable` (a half-filled form is never lost to a stray
 * click). `shown` follows the opening motion and the initial focus, so a screen that moves focus on it has the last word
 * (FIX-9, D-648); `hidden` follows the closing motion.
 */
@Component({
  selector: 'lx-dialog',
  imports: [NgTemplateOutlet, NgIcon],
  viewProviders: [provideIcons(CLOSE_ICONS)],
  template: `
    <ng-template #panel>
      <div class="lx-dialog" [class.lx-dialog-flush]="flush()" [style.width]="width()">
        @if (header(); as title) {
          <div class="lx-dialog-header">
            <h2 class="lx-dialog-title" [id]="titleId">{{ title }}</h2>
            @if (closable()) {
              <button type="button" class="lx-dialog-close" [attr.aria-label]="closeLabel()" (click)="visible.set(false)">
                <ng-icon name="phosphorX" size="16" aria-hidden="true" />
              </button>
            }
          </div>
        }
        <div class="lx-dialog-body" data-testid="dialog-body"><ng-content /></div>
        @if (footer(); as f) {
          <div class="lx-dialog-footer" data-testid="dialog-footer"><ng-container [ngTemplateOutlet]="f.template" /></div>
        }
      </div>
    </ng-template>
  `,
  styles: `
    .lx-dialog {
      display: flex; flex-direction: column; max-width: calc(100vw - 32px); max-height: 90vh; line-height: 20px;
      background: var(--lx-surface); color: var(--lx-ink); border: 1px solid transparent; border-radius: var(--lx-r-overlay);
      box-shadow: var(--lx-overlay);
    }
    .lx-dialog-header { display: flex; align-items: center; justify-content: space-between; flex-shrink: 0; padding: 24px 24px 16px; }
    /* Section type in a 20 px line, as the title has always sat beside the 32 px close button. */
    .lx-dialog-title { font-size: 15px; line-height: 20px; font-weight: 600; letter-spacing: 0; }
    .lx-dialog-close {
      flex: none; display: inline-flex; align-items: center; justify-content: center; width: 32px; height: 32px; padding: 0;
      border: 1px solid transparent; border-radius: var(--lx-r-control); background: transparent; color: var(--lx-ink); cursor: pointer;
      transition: background-color var(--lx-t-fast) var(--lx-ease);
    }
    .lx-dialog-close:hover { background: var(--lx-sunken); }
    .lx-dialog-body { flex-grow: 1; overflow-y: auto; padding: 0 24px 24px; }
    .lx-dialog-footer { flex-shrink: 0; display: flex; justify-content: flex-end; gap: 8px; padding: 16px 24px 24px; border-top: 1px solid var(--lx-line); }
    /* A dialog whose content draws its own frame (the command palette): no padding, the corners clip it. */
    .lx-dialog-flush { overflow: hidden; }
    .lx-dialog-flush .lx-dialog-body { padding: 0; }
  `,
})
export class LxDialog {
  private readonly injector = inject(Injector);
  private readonly checker = inject(InteractivityChecker);

  readonly visible = model(false);
  /** The title; without one the dialog has no header and `label` names it. */
  readonly header = input<string | null>(null);
  readonly label = input<string | null>(null);
  readonly closeLabel = input('Close');
  readonly closable = input(true);
  readonly width = input('32rem');
  /** A click on the backdrop closes it. */
  readonly dismissable = input(false);
  /** `top`: 12 % of the window under the top edge (the command palette); otherwise centred. */
  readonly position = input<'center' | 'top'>('center');
  readonly flush = input(false);
  readonly role = input<'dialog' | 'alertdialog'>('dialog');
  /** The id of the element whose text describes it (a confirmation's message). */
  readonly describedBy = input<string | null>(null);
  readonly shown = output<void>();
  readonly hidden = output<void>();

  readonly titleId = `lx-dialog-title-${nextId++}`;
  protected readonly footer = contentChild(LxDialogFooter);
  private readonly panel = viewChild.required<TemplateRef<unknown>>('panel');

  private readonly overlay = new ModalOverlay({
    template: () => this.panel(),
    spec: () => {
      const position = createGlobalPositionStrategy(this.injector).centerHorizontally();
      return {
        role: this.role(),
        labelledBy: this.header() ? this.titleId : null,
        label: this.header() ? null : this.label(),
        describedBy: this.describedBy(),
        autoFocus: 'dialog',
        position: this.position() === 'top' ? position.top('12vh') : position.centerVertically(),
        paneClass: [],
        dismissable: this.dismissable(),
      };
    },
    dismiss: () => this.visible.set(false),
    afterRender: (container) => this.focusFirstControl(container),
    shown: () => this.shown.emit(),
    hidden: () => this.hidden.emit(),
  });

  constructor() {
    effect(() => {
      const open = this.visible();
      untracked(() => this.overlay.sync(open));
    });
  }

  /**
   * The first control of the body takes focus, else the footer's first, else the close button: the order PrimeNG's Dialog
   * used, so the close button (first in Tab order) is not where a form starts. CDK's `autoFocus: 'dialog'` focuses the dialog
   * only when focus is not already inside it, so whichever of the two runs first, this choice stands.
   */
  private focusFirstControl(container: HTMLElement): void {
    const active = document.activeElement;
    if (active && active !== container && container.contains(active)) { return; }
    const region = (selector: string) => {
      const el = container.querySelector(selector);
      return el ? firstTabbable(el, this.checker) : null;
    };
    (region('.lx-dialog-body') ?? region('.lx-dialog-footer') ?? container.querySelector<HTMLElement>('.lx-dialog-close'))?.focus();
  }
}
