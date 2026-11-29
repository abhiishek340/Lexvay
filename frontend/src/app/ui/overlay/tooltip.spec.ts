import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { LxDialog } from './dialog';
import { ESCAPE, settle } from './testing';
import { LxTooltip } from './tooltip';

@Component({
  imports: [LxTooltip, LxDialog],
  template: `
    <span id="term" tabindex="0" [lxTooltip]="why()" lxTooltipPosition="left" [lxTooltipDisabled]="off()">Blocked</span>
    <a id="named" href="/rules" aria-label="Rules" lxTooltip="Rules" lxTooltipPosition="right">R</a>
    <button id="slow" type="button" lxTooltip="Accept, key A" lxTooltipPosition="top" [lxTooltipShowDelay]="500">Accept</button>
    <lx-dialog header="Pages" [(visible)]="open"><button id="next" type="button" lxTooltip="Next page" lxTooltipPosition="bottom">Next</button></lx-dialog>
  `,
})
class Host {
  readonly why = signal('A signature already covers this requirement.');
  readonly off = signal(false);
  readonly open = signal(false);
}

const tooltip = () => document.querySelector<HTMLElement>('[role="tooltip"]');
const described = (el: Element) => (el.getAttribute('aria-describedby') ?? '').split(' ').filter(Boolean)
  .map((id) => document.getElementById(id)?.textContent ?? '').join(' ');

async function render() {
  const fixture = TestBed.createComponent(Host);
  await settle(fixture);
  return fixture;
}

describe('LxTooltip', () => {
  beforeEach(() => vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] }));
  afterEach(() => vi.useRealTimers());

  it('describes its element by the same text, so it is heard without the overlay', async () => {
    await render();
    const term = document.getElementById('term')!;
    expect(described(term)).toBe('A signature already covers this requirement.');
    expect(tooltip()).toBeNull();
  });

  it('shows on focus and on hover, and hides when either ends', async () => {
    const fixture = await render();
    const term = document.getElementById('term')!;
    term.dispatchEvent(new FocusEvent('focusin', { bubbles: true }));
    vi.runAllTimers();
    await settle(fixture);
    expect(tooltip()?.textContent?.trim()).toBe('A signature already covers this requirement.');
    term.dispatchEvent(new FocusEvent('focusout', { bubbles: true }));
    expect(tooltip()).toBeNull();

    term.dispatchEvent(new MouseEvent('mouseenter'));
    vi.runAllTimers();
    await settle(fixture);
    expect(tooltip()).not.toBeNull();
    term.dispatchEvent(new MouseEvent('mouseleave'));
    expect(tooltip()).toBeNull();
  });

  it('waits for its delay before it shows', async () => {
    const fixture = await render();
    const slow = document.getElementById('slow')!;
    slow.dispatchEvent(new MouseEvent('mouseenter'));
    vi.advanceTimersByTime(499);
    await settle(fixture);
    expect(tooltip()).toBeNull();
    vi.advanceTimersByTime(1);
    await settle(fixture);
    expect(tooltip()?.textContent?.trim()).toBe('Accept, key A');
  });

  it('closes on Escape and leaves the key to the dialog under it', async () => {
    const fixture = await render();
    fixture.componentInstance.open.set(true);
    await settle(fixture);
    const next = document.getElementById('next')!;
    next.focus();
    next.dispatchEvent(new FocusEvent('focusin', { bubbles: true }));
    vi.runAllTimers();
    await settle(fixture);
    expect(tooltip()?.textContent?.trim()).toBe('Next page');

    next.dispatchEvent(new KeyboardEvent('keydown', ESCAPE));
    expect(tooltip()).toBeNull();
    expect(fixture.componentInstance.open()).toBe(false);
  });

  it('shows and describes nothing when switched off, and does not repeat an aria-label', async () => {
    const fixture = await render();
    const term = document.getElementById('term')!;
    fixture.componentInstance.off.set(true);
    await settle(fixture);
    expect(described(term)).toBe('');
    term.dispatchEvent(new MouseEvent('mouseenter'));
    vi.runAllTimers();
    await settle(fixture);
    expect(tooltip()).toBeNull();

    expect(document.getElementById('named')!.hasAttribute('aria-describedby')).toBe(false);
  });
});
