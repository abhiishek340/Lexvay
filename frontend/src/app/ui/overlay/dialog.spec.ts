import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { LxDialog, LxDialogFooter } from './dialog';
import { ESCAPE, giveElementsABox, openDialog, settle } from './testing';

@Component({
  imports: [LxDialog, LxDialogFooter],
  template: `
    <button id="opener" type="button" (click)="open.set(true)">Edit</button>
    <lx-dialog header="Edit source" [(visible)]="open" closeLabel="Cancel editing" [dismissable]="dismissable()" (shown)="shown = shown + 1" (hidden)="hidden = hidden + 1">
      @if (withFields()) {
        <input id="field" aria-label="Label" />
        <input id="picker" aria-label="Date" (keydown.escape)="$event.preventDefault()" />
      }
      <ng-template lxDialogFooter><button id="cancel" type="button" (click)="open.set(false)">Cancel</button><button id="save" type="button">Save</button></ng-template>
    </lx-dialog>
  `,
})
class Host {
  readonly open = signal(false);
  readonly withFields = signal(true);
  readonly dismissable = signal(false);
  shown = 0;
  hidden = 0;
}

async function render() {
  const fixture = TestBed.createComponent(Host);
  await settle(fixture);
  return fixture;
}

async function openFrom(fixture: Awaited<ReturnType<typeof render>>) {
  const opener = document.getElementById('opener') as HTMLButtonElement;
  opener.focus();
  opener.click();
  await settle(fixture);
  return opener;
}

describe('LxDialog', () => {
  let restore: () => void;
  beforeEach(() => { restore = giveElementsABox(); });
  afterEach(() => restore());

  it('opens as a modal dialog named by its title, with the body and the footer under it', async () => {
    const fixture = await render();
    expect(openDialog()).toBeNull();
    await openFrom(fixture);

    const dialog = openDialog()!;
    expect(dialog.getAttribute('role')).toBe('dialog');
    expect(dialog.getAttribute('aria-modal')).toBe('true');
    expect(document.getElementById(dialog.getAttribute('aria-labelledby')!)?.textContent).toBe('Edit source');
    expect(dialog.querySelector('[data-testid="dialog-body"] #field')).not.toBeNull();
    expect(dialog.querySelector('[data-testid="dialog-footer"] #save')).not.toBeNull();
    expect(dialog.querySelector('button[aria-label="Cancel editing"]')).not.toBeNull();
    expect(fixture.componentInstance.shown).toBe(1);
  });

  it('focuses the first control of the body, else the footer, and keeps Tab inside', async () => {
    const fixture = await render();
    await openFrom(fixture);
    expect(document.activeElement?.id).toBe('field');

    // CDK's trap: tabbing past the last control lands on the closing anchor, which sends focus to the first control.
    const anchors = openDialog()!.parentElement!.querySelectorAll<HTMLElement>('.cdk-focus-trap-anchor');
    expect(anchors.length).toBe(2);
    anchors[1].focus();
    expect(document.activeElement?.getAttribute('aria-label')).toBe('Cancel editing');
    anchors[0].focus();
    expect(document.activeElement?.id).toBe('save');
  });

  it('focuses the footer when the body has no control', async () => {
    const fixture = await render();
    fixture.componentInstance.withFields.set(false);
    await openFrom(fixture);
    expect(document.activeElement?.id).toBe('cancel');
  });

  it('closes on Escape and gives focus back to what opened it', async () => {
    const fixture = await render();
    const opener = await openFrom(fixture);
    document.activeElement!.dispatchEvent(new KeyboardEvent('keydown', ESCAPE));
    expect(fixture.componentInstance.open()).toBe(false);
    await settle(fixture);

    expect(openDialog()).toBeNull();
    expect(document.activeElement).toBe(opener);
    expect(fixture.componentInstance.hidden).toBe(1);
  });

  it('stays open on an Escape a control inside already took (a date picker closing its calendar, FIX-10)', async () => {
    const fixture = await render();
    await openFrom(fixture);
    const picker = document.getElementById('picker') as HTMLInputElement;
    picker.focus();
    picker.dispatchEvent(new KeyboardEvent('keydown', ESCAPE));
    await settle(fixture);
    expect(fixture.componentInstance.open()).toBe(true);
    expect(openDialog()).not.toBeNull();
  });

  it('keeps a half-filled form on a backdrop click unless it is dismissable', async () => {
    const fixture = await render();
    await openFrom(fixture);
    (document.querySelector('.cdk-overlay-backdrop') as HTMLElement).click();
    await settle(fixture);
    expect(fixture.componentInstance.open()).toBe(true);

    fixture.componentInstance.open.set(false);
    await settle(fixture);
    fixture.componentInstance.dismissable.set(true);
    await openFrom(fixture);
    (document.querySelector('.cdk-overlay-backdrop') as HTMLElement).click();
    await settle(fixture);
    expect(fixture.componentInstance.open()).toBe(false);
  });

  it('closes from its close button and from the owner', async () => {
    const fixture = await render();
    await openFrom(fixture);
    (openDialog()!.querySelector('button[aria-label="Cancel editing"]') as HTMLButtonElement).click();
    expect(fixture.componentInstance.open()).toBe(false);
    await settle(fixture);
    expect(openDialog()).toBeNull();

    await openFrom(fixture);
    fixture.componentInstance.open.set(false);
    await settle(fixture);
    expect(openDialog()).toBeNull();
  });

  it('hides the page behind it from assistive technology only while it is open', async () => {
    const fixture = await render();
    const page = fixture.nativeElement as HTMLElement;
    await openFrom(fixture);
    expect(page.closest('[aria-hidden="true"]')).not.toBeNull();
    fixture.componentInstance.open.set(false);
    await settle(fixture);
    expect(page.closest('[aria-hidden="true"]')).toBeNull();
  });
});
