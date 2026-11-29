import { Component, viewChild } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { LxConfirm } from './confirm';
import { LxDialogFooter } from './dialog';
import { ESCAPE, giveElementsABox, openDialog, settle } from './testing';

@Component({
  imports: [LxConfirm, LxDialogFooter],
  template: `
    <button id="leave" type="button">Leave</button>
    <lx-confirm #confirm header="Discard unsaved changes?" closeLabel="Close and keep editing">
      <p>The list has edits that are not saved.</p>
      <ng-template lxDialogFooter>
        <button id="keep" type="button" (click)="confirm.answer(false)">Keep editing</button>
        <button id="discard" type="button" (click)="confirm.answer(true)">Discard changes</button>
      </ng-template>
    </lx-confirm>
  `,
})
class Host {
  readonly confirm = viewChild.required<LxConfirm>('confirm');
}

async function ask() {
  const fixture = TestBed.createComponent(Host);
  await settle(fixture);
  const opener = document.getElementById('leave') as HTMLButtonElement;
  opener.focus();
  const answer = fixture.componentInstance.confirm().ask();
  await settle(fixture);
  return { fixture, opener, answer };
}

describe('LxConfirm', () => {
  let restore: () => void;
  beforeEach(() => { restore = giveElementsABox(); });
  afterEach(() => restore());

  it('is a modal alertdialog named by its question and described by its message', async () => {
    await ask();
    const dialog = openDialog()!;
    expect(dialog.getAttribute('role')).toBe('alertdialog');
    expect(dialog.getAttribute('aria-modal')).toBe('true');
    expect(document.getElementById(dialog.getAttribute('aria-labelledby')!)?.textContent).toBe('Discard unsaved changes?');
    expect(document.getElementById(dialog.getAttribute('aria-describedby')!)?.textContent?.trim()).toBe('The list has edits that are not saved.');
  });

  it('focuses the first answer, and keeps Tab among its controls', async () => {
    await ask();
    expect(document.activeElement?.id).toBe('keep');
    const anchors = openDialog()!.parentElement!.querySelectorAll<HTMLElement>('.cdk-focus-trap-anchor');
    anchors[0].focus();
    expect(document.activeElement?.id).toBe('discard');
  });

  it('answers true only from the accept button, and closes', async () => {
    const { fixture, opener, answer } = await ask();
    (document.getElementById('discard') as HTMLButtonElement).click();
    await expect(answer).resolves.toBe(true);
    await settle(fixture);
    expect(openDialog()).toBeNull();
    expect(document.activeElement).toBe(opener);
  });

  it('answers false on Escape and gives focus back', async () => {
    const { fixture, opener, answer } = await ask();
    document.activeElement!.dispatchEvent(new KeyboardEvent('keydown', ESCAPE));
    await settle(fixture);
    await expect(answer).resolves.toBe(false);
    expect(openDialog()).toBeNull();
    expect(document.activeElement).toBe(opener);
  });

  it('answers false from the reject button and from its close button', async () => {
    const first = await ask();
    (document.getElementById('keep') as HTMLButtonElement).click();
    await expect(first.answer).resolves.toBe(false);
    await settle(first.fixture);

    const again = first.fixture.componentInstance.confirm().ask();
    await settle(first.fixture);
    (openDialog()!.querySelector('button[aria-label="Close and keep editing"]') as HTMLButtonElement).click();
    await settle(first.fixture);
    await expect(again).resolves.toBe(false);
  });
});
