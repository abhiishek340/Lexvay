import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { LxDialog } from './dialog';
import { Sheet } from './sheet';
import { ESCAPE, giveElementsABox, openDialog, settle } from './testing';

@Component({
  imports: [Sheet, LxDialog],
  template: `
    <button id="answer" type="button" (click)="open.set(true)">Provide evidence</button>
    <lx-sheet heading="Provide evidence" headingId="answer-heading" [open]="open()" (closed)="closes = closes + 1; open.set(false)" closeLabel="Close without sending">
      <input id="comment" aria-label="Comment" />
      <button id="range" type="button" (click)="range.set(true)">Select by range</button>
      <lx-dialog header="Select passage by character range" [(visible)]="range" closeLabel="Cancel selection"><input id="start" aria-label="Start" /></lx-dialog>
    </lx-sheet>
  `,
})
class Host {
  readonly open = signal(false);
  readonly range = signal(false);
  closes = 0;
}

async function openSheet() {
  const fixture = TestBed.createComponent(Host);
  await settle(fixture);
  const opener = document.getElementById('answer') as HTMLButtonElement;
  opener.focus();
  opener.click();
  await settle(fixture);
  return { fixture, opener };
}

const sheet = () => document.querySelector<HTMLElement>('.lx-sheet-pane [aria-modal="true"]');

describe('Sheet', () => {
  let restore: () => void;
  beforeEach(() => { restore = giveElementsABox(); });
  afterEach(() => restore());

  it('is a modal dialog at the right, named by its heading, which takes focus', async () => {
    await openSheet();
    const dialog = sheet()!;
    expect(dialog.getAttribute('role')).toBe('dialog');
    expect(dialog.getAttribute('aria-modal')).toBe('true');
    expect(dialog.getAttribute('aria-labelledby')).toBe('answer-heading');
    expect(document.activeElement?.id).toBe('answer-heading');
    expect(dialog.querySelector('#comment')).not.toBeNull();
  });

  it('keeps Tab inside', async () => {
    await openSheet();
    const anchors = sheet()!.parentElement!.querySelectorAll<HTMLElement>('.cdk-focus-trap-anchor');
    anchors[1].focus();
    expect(document.activeElement?.getAttribute('aria-label')).toBe('Close without sending');
    anchors[0].focus();
    expect(document.activeElement?.id).toBe('range');
  });

  it('asks to close on Escape, on its close button and on the backdrop, and focus goes back', async () => {
    const { fixture, opener } = await openSheet();
    document.activeElement!.dispatchEvent(new KeyboardEvent('keydown', ESCAPE));
    await settle(fixture);
    expect(fixture.componentInstance.closes).toBe(1);
    expect(sheet()).toBeNull();
    expect(document.activeElement).toBe(opener);

    opener.click();
    await settle(fixture);
    (sheet()!.querySelector('button[aria-label="Close without sending"]') as HTMLButtonElement).click();
    await settle(fixture);
    expect(fixture.componentInstance.closes).toBe(2);

    opener.click();
    await settle(fixture);
    (document.querySelector('.cdk-overlay-backdrop') as HTMLElement).click();
    await settle(fixture);
    expect(fixture.componentInstance.closes).toBe(3);
  });

  it('leaves Escape to a dialog opened above it (D-265)', async () => {
    const { fixture } = await openSheet();
    const range = document.getElementById('range') as HTMLButtonElement;
    range.focus();
    range.click();
    await settle(fixture);
    expect(document.activeElement?.id).toBe('start');

    document.activeElement!.dispatchEvent(new KeyboardEvent('keydown', ESCAPE));
    await settle(fixture);
    expect(fixture.componentInstance.range()).toBe(false);
    expect(fixture.componentInstance.closes).toBe(0);
    expect(sheet()).not.toBeNull();
    expect(document.activeElement?.id).toBe('range');
    expect(openDialog()).toBe(sheet());
  });
});
