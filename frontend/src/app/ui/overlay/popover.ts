import { FocusTrap, FocusTrapFactory, InteractivityChecker } from '@angular/cdk/a11y';
import { hasModifierKey } from '@angular/cdk/keycodes';
import { ConnectedPosition, OverlayRef, createFlexibleConnectedPositionStrategy, createNoopScrollStrategy, createOverlayRef } from '@angular/cdk/overlay';
import { TemplatePortal } from '@angular/cdk/portal';
import { Component, DestroyRef, ElementRef, Injector, TemplateRef, ViewContainerRef, afterNextRender, inject, input, output, signal, viewChild } from '@angular/core';
import { Subscription } from 'rxjs';
import { OVERLAY_LEAVING, OVERLAY_PANE, firstTabbable, motionSettled } from './motion';

/**
 * Under its anchor (above when there is no room below), left edges aligned while the panel fits the window that way, else
 * right edges aligned, pushed to the window's left edge when even that does not fit: PrimeNG's Popover placed it so.
 */
const LEFT_ALIGNED: ConnectedPosition[] = [
  { originX: 'start', originY: 'bottom', overlayX: 'start', overlayY: 'top' },
  { originX: 'start', originY: 'top', overlayX: 'start', overlayY: 'bottom' },
];
const RIGHT_ALIGNED: ConnectedPosition[] = [
  { originX: 'end', originY: 'bottom', overlayX: 'end', overlayY: 'top' },
  { originX: 'end', originY: 'top', overlayX: 'end', overlayY: 'bottom' },
];

/** Twice the overlay radius: how far the arrow keeps from a corner when the panel is not aligned with its anchor's left edge. */
const ARROW_INSET = 16;

/**
 * A popover (DESIGN.md "Overlays", D-743): a panel anchored to the element that opened it, on CDK Overlay, with the overlay
 * elevation, an 8 px radius and the small arrow towards its anchor. It is a named dialog (`role="dialog"`, `aria-modal`)
 * that keeps Tab inside while focus is in it. Opening moves focus to its first control, or to the panel when it has
 * none (`focusOnOpen`, off for a card that follows the pointer); Escape closes it and returns focus to the anchor when
 * focus was inside. A click outside it (not on its anchor, which toggles it), a scroll of anything that holds the anchor
 * and a resize of the window close it. The account menu, the work queue, Coverage's cell card and Help use it.
 *   <button (click)="menu.toggle($any($event.currentTarget))">…</button> <lx-popover #menu label="Account">…</lx-popover>
 */
@Component({
  selector: 'lx-popover',
  template: `
    <ng-template #panel>
      <div #box class="lx-popover" [class.lx-popover-above]="above()" role="dialog" aria-modal="true" [attr.aria-label]="label()" tabindex="-1"
           [style.--lx-popover-arrow.px]="arrow()">
        <ng-content />
      </div>
    </ng-template>
  `,
  styles: `
    .lx-popover {
      --lx-popover-arrow: 0px;
      position: relative; margin-top: 6px; padding: 12px; line-height: 20px; outline: none;
      background: var(--lx-surface); color: var(--lx-ink); border: 1px solid transparent; border-radius: var(--lx-r-overlay);
      box-shadow: var(--lx-overlay);
    }
    .lx-popover-above { margin-top: 0; margin-bottom: 6px; }
    /* The arrow: a 4 px surface triangle on the edge that faces the anchor, 18 px in from the left. */
    .lx-popover::after {
      content: ''; position: absolute; bottom: 100%; left: calc(1.125rem + var(--lx-popover-arrow)); width: 0; height: 0; pointer-events: none;
      margin-left: -4px; border: 4px solid transparent; border-bottom-color: var(--lx-surface);
    }
    .lx-popover-above::after { bottom: auto; top: 100%; border-bottom-color: transparent; border-top-color: var(--lx-surface); }
  `,
})
export class LxPopover {
  private readonly injector = inject(Injector);
  private readonly viewContainer = inject(ViewContainerRef);
  private readonly focusTraps = inject(FocusTrapFactory);
  private readonly checker = inject(InteractivityChecker);

  readonly label = input.required<string>();
  readonly focusOnOpen = input(true);
  readonly shown = output<void>();
  readonly hidden = output<void>();

  /** Open; false from the moment it starts to fade out. */
  readonly isOpen = signal(false);
  /** The element it is anchored to while open. */
  readonly anchor = signal<HTMLElement | null>(null);
  protected readonly above = signal(false);
  protected readonly arrow = signal(0);

  private readonly panel = viewChild.required<TemplateRef<unknown>>('panel');
  private readonly box = viewChild<ElementRef<HTMLElement>>('box');
  private ref: OverlayRef | null = null;
  private trap: FocusTrap | null = null;
  private leaving = false;
  private subscriptions = new Subscription();
  private readonly onScroll = (event: Event) => {
    const anchor = this.anchor();
    if (anchor && (event.target === document || (event.target instanceof Node && event.target.contains(anchor)))) { this.hide(); }
  };
  private readonly onResize = () => this.hide();

  constructor() {
    inject(DestroyRef).onDestroy(() => this.dispose());
  }

  /** Opens it under `anchor`, or closes it when it is open there already; open under another anchor, it moves. */
  toggle(anchor: HTMLElement): void {
    if (this.isOpen() && this.anchor() === anchor) {
      this.hide();
    } else {
      this.show(anchor);
    }
  }

  /** Opens it under `anchor`; already open, it moves there. */
  show(anchor: HTMLElement): void {
    if (this.ref && !this.leaving) {
      this.anchor.set(anchor);
      this.positionStrategy(anchor);
      return;
    }
    this.dispose();
    this.anchor.set(anchor);
    const ref = createOverlayRef(this.injector, {
      positionStrategy: this.positionStrategy(anchor),
      scrollStrategy: createNoopScrollStrategy(),
      panelClass: OVERLAY_PANE,
    });
    this.ref = ref;
    this.leaving = false;
    ref.attach(new TemplatePortal(this.panel(), this.viewContainer));
    this.isOpen.set(true);
    this.subscriptions.add(ref.keydownEvents().subscribe((event) => {
      if (event.key === 'Escape' && !hasModifierKey(event) && !this.leaving) {
        const back = this.contains(document.activeElement) ? this.anchor() : null;
        void this.hide();
        back?.focus();
      }
    }));
    this.subscriptions.add(ref.outsidePointerEvents().subscribe((event) => {
      if (!(event.target instanceof Node && this.anchor()?.contains(event.target))) { this.hide(); }
    }));
    document.addEventListener('scroll', this.onScroll, { capture: true, passive: true });
    window.addEventListener('resize', this.onResize);
    afterNextRender(() => {
      const box = this.box()?.nativeElement;
      if (this.ref !== ref || !box) { return; }
      this.trap = this.focusTraps.create(box);
      if (this.focusOnOpen()) { (firstTabbable(box, this.checker) ?? box).focus(); }
      this.shown.emit();
    }, { injector: this.injector });
  }

  /** Closes it after its fading motion; focus stays where it is. */
  async hide(): Promise<void> {
    const ref = this.ref;
    if (!ref || this.leaving) { return; }
    this.leaving = true;
    this.isOpen.set(false);
    ref.addPanelClass(OVERLAY_LEAVING);
    await motionSettled(ref.overlayElement);
    if (this.ref === ref) {
      this.dispose();
      this.hidden.emit();
    }
  }

  /** Whether `node` is inside the open panel. */
  contains(node: Node | null): boolean {
    return !!node && !!this.ref?.overlayElement.contains(node);
  }

  private positionStrategy(anchor: HTMLElement) {
    let aligned = LEFT_ALIGNED;
    const strategy = createFlexibleConnectedPositionStrategy(this.injector, anchor)
      .withPositions(aligned).withFlexibleDimensions(false).withPush(true).withViewportMargin(0);
    strategy.positionChanges.subscribe((change) => {
      this.above.set(change.connectionPair.overlayY === 'bottom');
      afterNextRender(() => {
        const box = this.box()?.nativeElement;
        if (!box || this.ref?.getConfig().positionStrategy !== strategy) { return; }
        // The panel's width is known only once it is drawn: right-align it if left-aligned it would leave the window.
        const fits = anchor.getBoundingClientRect().left + box.offsetWidth <= document.documentElement.clientWidth ? LEFT_ALIGNED : RIGHT_ALIGNED;
        if (fits !== aligned) {
          aligned = fits;
          strategy.withPositions(aligned).apply();
          return;
        }
        this.placeArrow(anchor, box);
      }, { injector: this.injector });
    });
    this.ref?.updatePositionStrategy(strategy);
    return strategy;
  }

  /** Points the arrow at the anchor's left edge when the panel had to move left of it (PrimeNG's Popover did the same). */
  private placeArrow(anchor: HTMLElement, box: HTMLElement): void {
    const shift = anchor.getBoundingClientRect().left - box.getBoundingClientRect().left;
    this.arrow.set(shift > 0 ? shift - ARROW_INSET : 0);
  }

  private dispose(): void {
    document.removeEventListener('scroll', this.onScroll, { capture: true });
    window.removeEventListener('resize', this.onResize);
    this.subscriptions.unsubscribe();
    this.subscriptions = new Subscription();
    this.trap?.destroy();
    this.trap = null;
    this.ref?.dispose();
    this.ref = null;
    this.leaving = false;
    this.isOpen.set(false);
    this.anchor.set(null);
  }
}
