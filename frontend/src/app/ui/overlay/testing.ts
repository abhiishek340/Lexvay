import { ComponentFixture, TestBed } from '@angular/core/testing';

/**
 * jsdom lays nothing out, so every element has no box and CDK's InteractivityChecker finds nothing visible to focus.
 * The overlay specs give every element one 1-pixel box for their duration; the checker's other rules (disabled,
 * tabindex, hidden by `display: none` or `visibility`) still apply. Returns the function that takes the boxes away again.
 */
export function giveElementsABox(): () => void {
  const original = Element.prototype.getClientRects;
  Element.prototype.getClientRects = function () {
    return [{ x: 0, y: 0, top: 0, left: 0, right: 1, bottom: 1, width: 1, height: 1 }] as unknown as DOMRectList;
  };
  return () => { Element.prototype.getClientRects = original; };
}

/** Runs change detection and the render hooks (CDK's initial focus, the overlays' own), then waits for the tasks they start. */
export async function settle(fixture: ComponentFixture<unknown>): Promise<void> {
  fixture.detectChanges();
  TestBed.tick();
  await fixture.whenStable();
  TestBed.tick();
  await fixture.whenStable();
}

export const ESCAPE: KeyboardEventInit = { key: 'Escape', keyCode: 27, bubbles: true, cancelable: true };

/** The open modal overlay CDK Dialog drew: the element with the role, the name and `aria-modal`. */
export function openDialog(): HTMLElement | null {
  return document.querySelector<HTMLElement>('.cdk-overlay-container [aria-modal="true"]');
}
