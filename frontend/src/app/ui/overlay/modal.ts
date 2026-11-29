import { AutoFocusTarget, Dialog, DialogRef } from '@angular/cdk/dialog';
import { hasModifierKey } from '@angular/cdk/keycodes';
import { PositionStrategy } from '@angular/cdk/overlay';
import { DestroyRef, Injector, TemplateRef, afterNextRender, inject } from '@angular/core';
import { OVERLAY_LEAVING, OVERLAY_PANE, motionSettled } from './motion';

/** How one opening of a modal overlay is announced, placed and focused. */
export interface ModalSpec {
  readonly role: 'dialog' | 'alertdialog';
  /** The id of the element that names it, or null when `label` names it. */
  readonly labelledBy: string | null;
  readonly label: string | null;
  readonly describedBy: string | null;
  /** CDK Dialog's initial focus: a target or a CSS selector inside the overlay. */
  readonly autoFocus: AutoFocusTarget | string;
  readonly position: PositionStrategy;
  /** Classes for the overlay pane besides the motion class. */
  readonly paneClass: readonly string[];
  /** Whether a click on the backdrop dismisses it. */
  readonly dismissable: boolean;
}

/** What the component that owns the overlay learns and decides. */
export interface ModalHooks {
  readonly template: () => TemplateRef<unknown>;
  readonly spec: () => ModalSpec;
  /** The person asked to close it (Escape, the backdrop) or something outside closed it: the owner sets its state to closed. */
  readonly dismiss: () => void;
  /** Runs once the overlay has rendered, with the dialog element, beside CDK's initial focus (in either order); it may move focus. */
  readonly afterRender?: (container: HTMLElement) => void;
  /** The opening motion has finished and focus is in place. */
  readonly shown?: () => void;
  /** The closing motion has finished and the overlay is gone; focus is back where it was. */
  readonly hidden?: () => void;
}

/**
 * One modal overlay on CDK Dialog (D-740): `aria-modal`, its role and name, CDK's focus trap, initial focus and focus restore,
 * CDK's backdrop and body scroll block. The owner calls `sync(open)` whenever its open state changes. Opening fades the pane
 * in and rises it 4 px over 150 ms; closing fades it out (and the backdrop with it) and only then disposes the overlay, so
 * focus returns once the overlay has gone. Under reduced motion both are instant. Escape dismisses unless something inside
 * already took the key (`defaultPrevented`): the date picker that closes its calendar on it, a select that closes its
 * list (FIX-10, D-651). CDK hands keys to the topmost overlay only, so a dialog above a sheet takes Escape alone (D-265).
 */
export class ModalOverlay {
  private readonly dialog = inject(Dialog);
  private readonly injector = inject(Injector);
  private ref: DialogRef | null = null;
  private leaving = false;
  private destroyed = false;

  constructor(private readonly hooks: ModalHooks) {
    // The owner went (its screen closed): the overlay goes at once and tells nobody.
    inject(DestroyRef).onDestroy(() => {
      this.destroyed = true;
      this.ref?.close();
    });
  }

  /** The CDK dialog element of the current opening (role, name, `aria-modal`), while it is open. */
  get container(): HTMLElement | null {
    return this.ref?.overlayRef.overlayElement.querySelector<HTMLElement>('[aria-modal]') ?? null;
  }

  sync(open: boolean): void {
    if (open) {
      this.open();
    } else {
      void this.close();
    }
  }

  private open(): void {
    if (this.ref && !this.leaving) { return; }
    // Opened again while the last opening was still fading out: that one goes at once, silently.
    const fading = this.ref;
    this.ref = null;
    fading?.close();
    const spec = this.hooks.spec();
    const ref = this.dialog.open(this.hooks.template(), {
      role: spec.role,
      ariaModal: true,
      ariaLabelledBy: spec.labelledBy,
      ariaLabel: spec.label,
      ariaDescribedBy: spec.describedBy,
      autoFocus: spec.autoFocus,
      restoreFocus: true,
      // Escape and the backdrop are decided here, not by CDK: a key something inside took must not close it.
      disableClose: true,
      hasBackdrop: true,
      backdropClass: 'lx-backdrop',
      panelClass: [OVERLAY_PANE, ...spec.paneClass],
      positionStrategy: spec.position,
      injector: this.injector,
    });
    this.ref = ref;
    this.leaving = false;
    ref.keydownEvents.subscribe((event) => {
      if (event.key === 'Escape' && !event.defaultPrevented && !hasModifierKey(event) && !this.leaving) {
        event.preventDefault();
        this.hooks.dismiss();
      }
    });
    ref.backdropClick.subscribe(() => {
      if (spec.dismissable && !this.leaving) { this.hooks.dismiss(); }
    });
    ref.closed.subscribe(() => this.closed(ref));
    // After the first render: the owner's own focus choice, then the opening motion's end.
    afterNextRender(() => {
      const container = this.container;
      if (this.ref !== ref || !container) { return; }
      this.hooks.afterRender?.(container);
      void motionSettled(ref.overlayRef.overlayElement).then(() => {
        if (this.ref === ref && !this.leaving) { this.hooks.shown?.(); }
      });
    }, { injector: this.injector });
  }

  private async close(): Promise<void> {
    const ref = this.ref;
    if (!ref || this.leaving) { return; }
    this.leaving = true;
    ref.overlayRef.addPanelClass(OVERLAY_LEAVING);
    ref.overlayRef.detachBackdrop();
    await motionSettled(ref.overlayRef.overlayElement);
    if (this.ref === ref) { ref.close(); }
  }

  /** CDK closed the dialog: after the closing motion, or by itself (a back navigation, the owner destroyed). */
  private closed(ref: DialogRef): void {
    // An opening replaced by a newer one, or an owner that is gone, has nobody left to tell.
    if (this.ref !== ref || this.destroyed) { return; }
    const asked = this.leaving;
    this.ref = null;
    this.leaving = false;
    if (!asked) { this.hooks.dismiss(); }
    this.hooks.hidden?.();
  }
}
