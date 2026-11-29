import { Component, viewChild } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { LxPopover } from './popover';
import { ESCAPE, giveElementsABox, settle } from './testing';

@Component({
  imports: [LxPopover],
  template: `
    <button #trigger id="trigger" type="button" (click)="menu.toggle(trigger)">Account</button>
    <button id="elsewhere" type="button">Elsewhere</button>
    <lx-popover #menu label="Account" (shown)="shown = shown + 1" (hidden)="hidden = hidden + 1">
      <p>Riley Chen</p>
      <button id="light" type="button">Light</button>
      <button id="out" type="button">Sign out</button>
    </lx-popover>
    <lx-popover #card label="Evidence" [focusOnOpen]="false"><p>2 quotes</p></lx-popover>
  `,
})
class Host {
  readonly menu = viewChild.required<LxPopover>('menu');
  readonly card = viewChild.required<LxPopover>('card');
  shown = 0;
  hidden = 0;
}

const panel = (name: string) => document.querySelector<HTMLElement>(`.cdk-overlay-container [role="dialog"][aria-label="${name}"]`);

async function openMenu() {
  const fixture = TestBed.createComponent(Host);
  await settle(fixture);
  const trigger = document.getElementById('trigger') as HTMLButtonElement;
  trigger.focus();
  trigger.click();
  await settle(fixture);
  return { fixture, trigger };
}

describe('LxPopover', () => {
  let restore: () => void;
  beforeEach(() => { restore = giveElementsABox(); });
  afterEach(() => restore());

  it('opens as a named modal dialog and moves focus to its first control', async () => {
    const { fixture } = await openMenu();
    const dialog = panel('Account')!;
    expect(dialog.getAttribute('aria-modal')).toBe('true');
    expect(dialog.textContent).toContain('Riley Chen');
    expect(document.activeElement?.id).toBe('light');
    expect(fixture.componentInstance.menu().isOpen()).toBe(true);
    expect(fixture.componentInstance.shown).toBe(1);
  });

  it('keeps Tab inside while focus is in it', async () => {
    await openMenu();
    const anchors = panel('Account')!.parentElement!.querySelectorAll<HTMLElement>('.cdk-focus-trap-anchor');
    expect(anchors.length).toBe(2);
    anchors[1].focus();
    expect(document.activeElement?.id).toBe('light');
    anchors[0].focus();
    expect(document.activeElement?.id).toBe('out');
  });

  it('closes on Escape and gives focus back to its anchor', async () => {
    const { fixture, trigger } = await openMenu();
    document.activeElement!.dispatchEvent(new KeyboardEvent('keydown', ESCAPE));
    await settle(fixture);
    expect(panel('Account')).toBeNull();
    expect(document.activeElement).toBe(trigger);
    expect(fixture.componentInstance.hidden).toBe(1);
  });

  it('toggles from its anchor and closes on a click outside it', async () => {
    const { fixture, trigger } = await openMenu();
    trigger.click();
    await settle(fixture);
    expect(panel('Account')).toBeNull();

    trigger.click();
    await settle(fixture);
    expect(panel('Account')).not.toBeNull();
    const elsewhere = document.getElementById('elsewhere')!;
    elsewhere.dispatchEvent(new MouseEvent('pointerdown', { bubbles: true }));
    elsewhere.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    await settle(fixture);
    expect(panel('Account')).toBeNull();
  });

  it('leaves focus where it is when it opens without taking it, and moves to a new anchor', async () => {
    const fixture = TestBed.createComponent(Host);
    await settle(fixture);
    const first = document.getElementById('trigger')!;
    const second = document.getElementById('elsewhere')!;
    first.focus();
    fixture.componentInstance.card().show(first);
    await settle(fixture);
    expect(panel('Evidence')).not.toBeNull();
    expect(document.activeElement).toBe(first);
    expect(fixture.componentInstance.card().contains(document.activeElement)).toBe(false);

    fixture.componentInstance.card().show(second);
    await settle(fixture);
    expect(fixture.componentInstance.card().anchor()).toBe(second);
    expect(document.querySelectorAll('[aria-label="Evidence"]').length).toBe(1);
  });
});
