import { Injectable, inject, signal } from '@angular/core';
import { MotionPreferences } from '../../core/motion';

/** An error is said at once (role="alert"); anything else waits for a pause in speech (role="status"). */
export type ToastSeverity = 'success' | 'info' | 'error';

/** What a call site says: MessageService's `add()` shape, so moving off PrimeNG changed only the injected service. */
export interface ToastMessage {
  readonly severity: ToastSeverity;
  readonly summary: string;
  readonly detail?: string;
}

/** A toast on screen; `leaving` while it fades out. */
export interface Toast extends ToastMessage {
  readonly id: number;
  readonly leaving: boolean;
}

/** How long a toast stays (DESIGN.md "States and feedback"), counted only while nobody is pointing at or in the stack. */
export const TOAST_LIFE_MS = 4000;
/** The fade out; with reduced motion a toast leaves at once. */
export const TOAST_FADE_MS = 150;

interface Clock {
  remaining: number;
  started: number;
  timer: ReturnType<typeof setTimeout> | null;
}

/**
 * The toasts of the whole application (D-744). `add()` shows one at the bottom right for 4 s; `pause()` and `resume()`
 * hold every clock while the person points at the stack or has focus in it, so nobody loses a message they are
 * reading (WCAG 2.2.1); `dismiss()` is the close button. The stack itself is `lx-toast` (toast.ts), which the shell
 * renders from the start so that its live regions exist before the first message.
 */
@Injectable({ providedIn: 'root' })
export class Toasts {
  private readonly motion = inject(MotionPreferences);
  private readonly list = signal<readonly Toast[]>([]);
  private readonly clocks = new Map<number, Clock>();
  private next = 1;
  private paused = false;

  /** Oldest first. */
  readonly all = this.list.asReadonly();

  add(message: ToastMessage): void {
    const id = this.next++;
    const { severity, summary, detail } = message;
    this.list.update((list) => [...list, { id, severity, summary, ...(detail ? { detail } : {}), leaving: false }]);
    const clock: Clock = { remaining: TOAST_LIFE_MS, started: 0, timer: null };
    this.clocks.set(id, clock);
    if (!this.paused) { this.start(id, clock); }
  }

  /** Fades the toast out and removes it; a toast already leaving is left alone. */
  dismiss(id: number): void {
    const clock = this.clocks.get(id);
    if (!clock) { return; }
    if (clock.timer !== null) { clearTimeout(clock.timer); }
    this.clocks.delete(id);
    if (this.motion.reduced()) {
      this.remove(id);
      return;
    }
    this.list.update((list) => list.map((t) => (t.id === id ? { ...t, leaving: true } : t)));
    setTimeout(() => this.remove(id), TOAST_FADE_MS);
  }

  /** Stops every clock where it is. */
  pause(): void {
    if (this.paused) { return; }
    this.paused = true;
    const now = Date.now();
    for (const clock of this.clocks.values()) {
      if (clock.timer === null) { continue; }
      clearTimeout(clock.timer);
      clock.timer = null;
      clock.remaining = Math.max(0, clock.remaining - (now - clock.started));
    }
  }

  /** Lets every clock run on with the time it had left. */
  resume(): void {
    if (!this.paused) { return; }
    this.paused = false;
    for (const [id, clock] of this.clocks) { this.start(id, clock); }
  }

  private start(id: number, clock: Clock): void {
    clock.started = Date.now();
    clock.timer = setTimeout(() => this.dismiss(id), clock.remaining);
  }

  private remove(id: number): void {
    this.list.update((list) => list.filter((t) => t.id !== id));
  }
}
