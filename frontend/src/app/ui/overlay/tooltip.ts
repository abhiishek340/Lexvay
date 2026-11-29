import { AriaDescriber } from '@angular/cdk/a11y';
import { ConnectedPosition, OverlayRef, createFlexibleConnectedPositionStrategy, createOverlayRef, createRepositionScrollStrategy } from '@angular/cdk/overlay';
import { ComponentPortal } from '@angular/cdk/portal';
import { Component, ComponentRef, DestroyRef, Directive, ElementRef, Injector, effect, inject, input, signal } from '@angular/core';
import { OVERLAY_PANE } from './motion';

export type TooltipSide = 'top' | 'bottom' | 'left' | 'right';

const SIDE: Record<TooltipSide, ConnectedPosition> = {
  top: { originX: 'center', originY: 'top', overlayX: 'center', overlayY: 'bottom' },
  bottom: { originX: 'center', originY: 'bottom', overlayX: 'center', overlayY: 'top' },
  left: { originX: 'start', originY: 'center', overlayX: 'end', overlayY: 'center' },
  right: { originX: 'end', originY: 'center', overlayX: 'start', overlayY: 'center' },
};
/** The side asked for, then its opposite, then the other two: a tooltip that does not fit flips before it turns. */
const FALLBACK: Record<TooltipSide, TooltipSide[]> = {
  top: ['top', 'bottom', 'right', 'left'],
  bottom: ['bottom', 'top', 'right', 'left'],
  left: ['left', 'right', 'top', 'bottom'],
  right: ['right', 'left', 'top', 'bottom'],
};

function sideOf(position: ConnectedPosition): TooltipSide {
  if (position.overlayY === 'bottom') { return 'top'; }
  if (position.overlayY === 'top') { return 'bottom'; }
  return position.overlayX === 'end' ? 'left' : 'right';
}

/** The tooltip itself: ink with paper text in Meta size, a 6 px arrow towards the element it explains. */
@Component({
  selector: 'lx-tooltip-panel',
  template: `
    <div [class]="'lx-tooltip lx-tooltip-' + side()" role="tooltip">
      <div class="lx-tooltip-arrow"></div>
      <div class="lx-tooltip-text">{{ text() }}</div>
    </div>
  `,
  styles: `
    .lx-tooltip { position: relative; max-width: 20rem; pointer-events: none; }
    .lx-tooltip-left, .lx-tooltip-right { padding: 0 6px; }
    .lx-tooltip-top, .lx-tooltip-bottom { padding: 6px 0; }
    .lx-tooltip-text {
      white-space: pre-line; word-break: break-word; padding: 4px 8px; border-radius: var(--lx-r-control);
      background: var(--lx-ink); color: var(--lx-paper); font-family: var(--lx-font-sans); font-size: 12px; line-height: 16px; font-weight: 400;
    }
    .lx-tooltip-arrow { position: absolute; width: 0; height: 0; border: 0 solid transparent; }
    .lx-tooltip-right .lx-tooltip-arrow { left: 0; top: 50%; margin-top: -6px; border-width: 6px 6px 6px 0; border-right-color: var(--lx-ink); }
    .lx-tooltip-left .lx-tooltip-arrow { right: 0; top: 50%; margin-top: -6px; border-width: 6px 0 6px 6px; border-left-color: var(--lx-ink); }
    .lx-tooltip-top .lx-tooltip-arrow { bottom: 0; left: 50%; margin-left: -6px; border-width: 6px 6px 0; border-top-color: var(--lx-ink); }
    .lx-tooltip-bottom .lx-tooltip-arrow { top: 0; left: 50%; margin-left: -6px; border-width: 0 6px 6px; border-bottom-color: var(--lx-ink); }
  `,
})
export class LxTooltipPanel {
  readonly text = signal('');
  readonly side = signal<TooltipSide>('right');
}

/**
 * A tooltip (DESIGN.md "Help", D-743): a short text shown while the pointer is over its element or the element has focus,
 * after `lxTooltipShowDelay` ms, on CDK Overlay. Escape closes it without taking the key, so a dialog under it still closes.
 * The element is described by the same text (`aria-describedby`, through CDK's AriaDescriber), so a screen reader hears
 * it without the overlay; a text that only repeats the element's `aria-label` is not added twice. An empty text or
 * `lxTooltipDisabled` shows and describes nothing.
 *   <span class="lx-term" tabindex="0" lxTooltip="Why it is blocked" lxTooltipPosition="left">Blocked</span>
 */
@Directive({
  selector: '[lxTooltip]',
  host: {
    '(mouseenter)': 'schedule()',
    '(mouseleave)': 'hide()',
    '(focusin)': 'schedule()',
    '(focusout)': 'hide()',
  },
})
export class LxTooltip {
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly injector = inject(Injector);
  private readonly describer = inject(AriaDescriber);

  readonly text = input('', { alias: 'lxTooltip' });
  readonly position = input<TooltipSide>('right', { alias: 'lxTooltipPosition' });
  readonly disabled = input(false, { alias: 'lxTooltipDisabled' });
  readonly showDelay = input(0, { alias: 'lxTooltipShowDelay' });

  private ref: OverlayRef | null = null;
  private panel: ComponentRef<LxTooltipPanel> | null = null;
  private timer = 0;
  /** Listened to only while it shows: a screen with a tooltip on every row adds no document listener per row. */
  private readonly onEscape = (event: KeyboardEvent) => {
    if (event.key === 'Escape') { this.hide(); }
  };

  constructor() {
    effect((onCleanup) => {
      const text = this.active();
      if (!text) {
        this.hide();
        return;
      }
      this.panel?.instance.text.set(text);
      this.describer.describe(this.host, text);
      onCleanup(() => this.describer.removeDescription(this.host, text));
    });
    inject(DestroyRef).onDestroy(() => {
      this.hide();
      this.ref?.dispose();
    });
  }

  /** The text to show, or '' when there is none or it is switched off. */
  private active(): string {
    return this.disabled() ? '' : this.text().trim();
  }

  schedule(): void {
    if (!this.active() || this.panel) { return; }
    clearTimeout(this.timer);
    this.timer = window.setTimeout(() => this.show(), this.showDelay());
  }

  hide(): void {
    clearTimeout(this.timer);
    document.removeEventListener('keydown', this.onEscape);
    if (this.ref?.hasAttached()) { this.ref.detach(); }
    this.panel = null;
  }

  private show(): void {
    const text = this.active();
    if (!text || !this.host.isConnected) { return; }
    const strategy = createFlexibleConnectedPositionStrategy(this.injector, this.host)
      .withPositions(FALLBACK[this.position()].map((side) => SIDE[side])).withFlexibleDimensions(false).withPush(false);
    strategy.positionChanges.subscribe((change) => this.panel?.instance.side.set(sideOf(change.connectionPair)));
    if (this.ref) {
      this.ref.updatePositionStrategy(strategy);
    } else {
      this.ref = createOverlayRef(this.injector, {
        positionStrategy: strategy, scrollStrategy: createRepositionScrollStrategy(this.injector), panelClass: [OVERLAY_PANE, 'lx-tooltip-pane'],
      });
    }
    this.panel = this.ref.attach(new ComponentPortal(LxTooltipPanel));
    this.panel.instance.text.set(text);
    this.panel.instance.side.set(this.position());
    this.panel.changeDetectorRef.detectChanges();
    this.ref.updatePosition();
    document.addEventListener('keydown', this.onEscape);
  }
}
