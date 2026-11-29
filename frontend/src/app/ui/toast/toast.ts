import { DOCUMENT, NgTemplateOutlet } from '@angular/common';
import {
  ApplicationRef, Component, ElementRef, EnvironmentInjector, EnvironmentProviders, computed, createComponent, effect, inject, provideAppInitializer,
} from '@angular/core';
import { NgIcon } from '@ng-icons/core';
import { Toast, Toasts } from './toasts';

/**
 * The toast stack, bottom right (DESIGN.md "States and feedback", D-744 and D-745). Two live regions are always in the
 * page from start-up, so the first message is announced like any other: errors in `role="alert"`, everything else in a
 * polite `role="status"`. Each toast is an overlay with words only and a close button; pointing at the stack or moving
 * focus into it holds every toast's clock (Toasts.pause).
 *
 * The stack is a child of `<body>`, beside the app and CDK's overlay container, never inside the shell (provideToastStack).
 * While a modal is open CDK Dialog hides every other child of `<body>` from assistive technology with `aria-hidden`,
 * which would silence a toast said as a dialog saves and closes; it leaves alone a child that carries `aria-live`. The
 * host's `aria-live="off"` says the stack itself is not live (its two regions are) and keeps it out of that sweep.
 */
@Component({
  selector: 'lx-toast',
  imports: [NgIcon, NgTemplateOutlet],
  host: {
    'aria-live': 'off',
    'data-testid': 'toasts',
    '(pointerenter)': 'point(true)',
    '(pointerleave)': 'point(false)',
    '(focusin)': 'focusIn($event)',
    '(focusout)': 'focusOut($event)',
  },
  template: `
    <div class="lx-toast-list" role="alert" aria-label="Errors" aria-live="assertive" aria-atomic="false">
      @for (t of errors(); track t.id) { <ng-container *ngTemplateOutlet="card; context: { $implicit: t }" /> }
    </div>
    <div class="lx-toast-list" role="status" aria-label="Notifications" aria-live="polite" aria-atomic="false">
      @for (t of notices(); track t.id) { <ng-container *ngTemplateOutlet="card; context: { $implicit: t }" /> }
    </div>
    <ng-template #card let-t>
      <div class="lx-toast" [class.lx-toast-leaving]="t.leaving" [attr.data-severity]="t.severity" [attr.data-toast]="t.id">
        <p class="lx-toast-summary">{{ t.summary }}</p>
        @if (t.detail) { <p class="lx-toast-detail">{{ t.detail }}</p> }
        <button type="button" class="lx-toast-close" aria-label="Dismiss" [disabled]="t.leaving" (click)="close(t)">
          <ng-icon name="phosphorX" size="14" aria-hidden="true" />
        </button>
      </div>
    </ng-template>
  `,
  styles: `
    :host {
      display: block; position: fixed; right: 20px; bottom: 20px; z-index: 2000; width: 300px; max-width: calc(100vw - 40px);
      pointer-events: none;
    }
    /* Both regions stay rendered while empty: a live region must be in the accessibility tree before its message. */
    .lx-toast-list { display: flex; flex-direction: column; gap: 8px; }
    .lx-toast-list + .lx-toast-list:not(:empty) { margin-top: 8px; }
    .lx-toast {
      position: relative; pointer-events: auto; box-sizing: border-box; padding: 12px 36px 12px 16px;
      background: var(--lx-surface); color: var(--lx-ink); border-radius: var(--lx-r-overlay); box-shadow: var(--lx-overlay);
      white-space: pre-line; overflow-wrap: anywhere;
      animation: lx-toast-in 150ms var(--lx-ease) both;
    }
    .lx-toast-leaving { animation: lx-toast-out 150ms var(--lx-ease) both; }
    .lx-toast-summary { font-size: 13px; line-height: 20px; font-weight: 600; }
    .lx-toast[data-severity='error'] .lx-toast-summary { color: var(--lx-missing); }
    .lx-toast-detail { font-size: 13px; line-height: 20px; color: var(--lx-ink-2); }
    .lx-toast-close {
      position: absolute; top: 4px; right: 4px; width: 24px; height: 24px; display: inline-flex; align-items: center;
      justify-content: center; padding: 0; border: 0; border-radius: var(--lx-r-control); background: transparent;
      color: var(--lx-ink-2); cursor: pointer; transition: background-color var(--lx-t-fast) var(--lx-ease), color var(--lx-t-fast) var(--lx-ease);
    }
    .lx-toast-close:hover { background: var(--lx-sunken); color: var(--lx-ink); }
    @keyframes lx-toast-in { from { opacity: 0; transform: translateY(4px); } }
    @keyframes lx-toast-out { to { opacity: 0; } }
    @media print { :host { display: none; } }
  `,
})
export class ToastStack {
  private readonly toasts = inject(Toasts);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  protected readonly errors = computed(() => this.toasts.all().filter((t) => t.severity === 'error'));
  protected readonly notices = computed(() => this.toasts.all().filter((t) => t.severity !== 'error'));
  private pointing = false;
  private focused = false;
  /** Where focus was before it entered the stack, to return it there when the last toast closes. */
  private returnFocus: HTMLElement | null = null;

  constructor() {
    // An empty stack holds nothing: the pointer or focus that was in it left with the last toast.
    effect(() => {
      if (this.toasts.all().length === 0) {
        this.pointing = false;
        this.focused = false;
        this.toasts.resume();
      }
    });
  }

  protected point(inside: boolean): void {
    this.pointing = inside;
    this.hold();
  }

  protected focusIn(event: FocusEvent): void {
    const from = event.relatedTarget;
    if (!this.focused && from instanceof HTMLElement && !this.host.contains(from)) { this.returnFocus = from; }
    this.focused = true;
    this.hold();
  }

  protected focusOut(event: FocusEvent): void {
    const to = event.relatedTarget;
    this.focused = to instanceof Node && this.host.contains(to);
    this.hold();
  }

  /**
   * Closes a toast. If the close button had focus, focus moves first, so it is never lost with the toast: to the next
   * toast's close button, or, after the last one, back where it came from (the page title if that has gone).
   */
  protected close(toast: Toast): void {
    const button = this.host.querySelector<HTMLElement>(`[data-toast="${toast.id}"] .lx-toast-close`);
    if (button && document.activeElement === button) { this.landingFor(button)?.focus(); }
    this.toasts.dismiss(toast.id);
  }

  private landingFor(button: HTMLElement): HTMLElement | null {
    const others = [...this.host.querySelectorAll<HTMLElement>('.lx-toast-close:not(:disabled)')].filter((b) => b !== button);
    if (others.length > 0) { return others[others.length - 1]; }
    if (this.returnFocus?.isConnected) { return this.returnFocus; }
    const heading = document.querySelector<HTMLElement>('main h1');
    heading?.setAttribute('tabindex', '-1');
    return heading;
  }

  private hold(): void {
    if (this.pointing || this.focused) { this.toasts.pause(); } else { this.toasts.resume(); }
  }
}

/**
 * Mounts the one toast stack at start-up as a child of `<body>` (see ToastStack), attached to the application so it
 * takes part in change detection like the root component.
 */
export function provideToastStack(): EnvironmentProviders {
  return provideAppInitializer(() => {
    const stack = createComponent(ToastStack, { environmentInjector: inject(EnvironmentInjector) });
    inject(ApplicationRef).attachView(stack.hostView);
    inject(DOCUMENT).body.append(stack.location.nativeElement);
  });
}
