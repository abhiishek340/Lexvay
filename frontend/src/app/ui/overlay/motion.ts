import { InteractivityChecker } from '@angular/cdk/a11y';

/** The pane class that fades an overlay in and rises it 4 px (overlays.css), and the class that fades it out. */
export const OVERLAY_PANE = 'lx-overlay-pane';
export const OVERLAY_LEAVING = 'lx-overlay-leaving';

/**
 * Resolves when the overlay motion running on `pane` itself has finished: the entering fade, or the leaving one once
 * OVERLAY_LEAVING is on. Only the pane's own `lx-overlay-*` animations count, never a spinner or a fade inside the
 * content. Under reduced motion their duration is zero and they finish at once; a browser without the Web Animations API
 * (or a pane with no motion) resolves at once too, so closing never waits on an `animationend` that does not come (D-265).
 */
export function motionSettled(pane: Element): Promise<void> {
  const own = pane.getAnimations?.().filter((a) => a instanceof CSSAnimation && a.animationName.startsWith('lx-overlay')) ?? [];
  return Promise.allSettled(own.map((a) => a.finished)).then(() => undefined);
}

/** The first element under `root` (in document order) that Tab reaches, or null. */
export function firstTabbable(root: Element, checker: InteractivityChecker): HTMLElement | null {
  for (const el of Array.from(root.querySelectorAll<HTMLElement>('*'))) {
    if (checker.isFocusable(el) && checker.isTabbable(el)) { return el; }
  }
  return null;
}
