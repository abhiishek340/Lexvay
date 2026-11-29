import { Dialog } from '@angular/cdk/dialog';
import { ApplicationRef, Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideIcons } from '@ng-icons/core';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { MotionPreferences } from '../../core/motion';
import { SHELL_ICONS } from '../../theme/icons';
import { ToastStack, provideToastStack } from './toast';
import { TOAST_FADE_MS, TOAST_LIFE_MS, Toasts } from './toasts';

function render(reduced = false) {
  TestBed.configureTestingModule({ providers: [provideIcons(SHELL_ICONS)] });
  TestBed.inject(MotionPreferences).reduced.set(reduced);
  const fixture = TestBed.createComponent(ToastStack);
  document.body.append(fixture.nativeElement);
  fixture.detectChanges();
  const root = fixture.nativeElement as HTMLElement;
  const toasts = TestBed.inject(Toasts);
  const settle = (): void => fixture.detectChanges();
  const status = (): HTMLElement => root.querySelector('[role="status"]')!;
  const alert = (): HTMLElement => root.querySelector('[role="alert"]')!;
  const cards = (): HTMLElement[] => [...root.querySelectorAll<HTMLElement>('.lx-toast')];
  const stack = (): HTMLElement => root;
  return { fixture, root, toasts, settle, status, alert, cards, stack };
}

describe('ToastStack', () => {
  beforeEach(() => { vi.useFakeTimers(); });
  afterEach(() => {
    vi.useRealTimers();
    document.body.innerHTML = '';
  });

  it('keeps both live regions in the page before any message, named, polite for notices and an alert for errors', () => {
    const { status, alert, cards } = render();
    expect(cards()).toEqual([]);
    expect(status().getAttribute('aria-live')).toBe('polite');
    expect(status().getAttribute('aria-label')).toBe('Notifications');
    expect(status().getAttribute('aria-atomic')).toBe('false');
    expect(alert().getAttribute('aria-label')).toBe('Errors');
    expect(alert().getAttribute('aria-atomic')).toBe('false');
  });

  it('announces a success or an info politely and an error at once, summary then detail, words only', () => {
    const { toasts, settle, status, alert } = render();
    toasts.add({ severity: 'success', summary: 'Copied', detail: 'The full head hash is on the clipboard.' });
    toasts.add({ severity: 'info', summary: 'Assessment started' });
    toasts.add({ severity: 'error', summary: 'Assessment failed', detail: 'Run it again.' });
    settle();
    expect([...status().querySelectorAll('.lx-toast')].map((c) => c.querySelector('.lx-toast-summary')!.textContent)).toEqual(['Copied', 'Assessment started']);
    expect(status().querySelector('.lx-toast-detail')!.textContent).toBe('The full head hash is on the clipboard.');
    expect(status().querySelectorAll('.lx-toast-detail')).toHaveLength(1);
    expect(alert().textContent).toContain('Assessment failed');
    expect(alert().textContent).toContain('Run it again.');
    expect(alert().querySelector('.lx-toast')!.getAttribute('data-severity')).toBe('error');
    // Words only: the one icon is the close button's, hidden from assistive technology behind the button's name.
    expect([...status().querySelectorAll('ng-icon')].map((i) => [i.getAttribute('name'), i.getAttribute('aria-hidden')])).toEqual([['phosphorX', 'true'], ['phosphorX', 'true']]);
  });

  it('stays 4 s, then fades for 150 ms and leaves', () => {
    const { toasts, settle, cards } = render();
    toasts.add({ severity: 'success', summary: 'PDF ready' });
    settle();
    vi.advanceTimersByTime(TOAST_LIFE_MS - 1);
    settle();
    expect(cards()).toHaveLength(1);
    expect(cards()[0].classList).not.toContain('lx-toast-leaving');
    vi.advanceTimersByTime(1);
    settle();
    expect(cards()[0].classList).toContain('lx-toast-leaving');
    expect(cards()[0].querySelector('button')!.disabled).toBe(true);
    vi.advanceTimersByTime(TOAST_FADE_MS);
    settle();
    expect(cards()).toEqual([]);
  });

  it('leaves at once without the fade under reduced motion', () => {
    const { toasts, settle, cards } = render(true);
    toasts.add({ severity: 'success', summary: 'PDF ready' });
    vi.advanceTimersByTime(TOAST_LIFE_MS);
    settle();
    expect(cards()).toEqual([]);
  });

  it('holds every clock while the pointer is on the stack, then runs on with the time that was left', () => {
    const { toasts, settle, cards, stack } = render();
    toasts.add({ severity: 'success', summary: 'Copied' });
    vi.advanceTimersByTime(3000);
    stack().dispatchEvent(new Event('pointerenter'));
    toasts.add({ severity: 'success', summary: 'Package ready' });
    vi.advanceTimersByTime(60_000);
    settle();
    expect(cards()).toHaveLength(2);
    stack().dispatchEvent(new Event('pointerleave'));
    vi.advanceTimersByTime(1000 + TOAST_FADE_MS);
    settle();
    expect(cards().map((c) => c.textContent!.trim())).toEqual(['Package ready']);
    vi.advanceTimersByTime(TOAST_LIFE_MS - 1000);
    settle();
    expect(cards()).toEqual([]);
  });

  it('holds while focus is in the stack, and runs on once it leaves', () => {
    const { toasts, settle, cards } = render();
    const outside = document.body.appendChild(document.createElement('button'));
    outside.focus();
    toasts.add({ severity: 'success', summary: 'Copied' });
    settle();
    cards()[0].querySelector('button')!.focus();
    vi.advanceTimersByTime(60_000);
    settle();
    expect(cards()).toHaveLength(1);
    outside.focus();
    vi.advanceTimersByTime(TOAST_LIFE_MS + TOAST_FADE_MS);
    settle();
    expect(cards()).toEqual([]);
  });

  it('closes from its button, and focus goes to the next toast, then back where it came from', () => {
    const { toasts, settle, cards } = render();
    const outside = document.body.appendChild(document.createElement('button'));
    outside.focus();
    toasts.add({ severity: 'success', summary: 'Copied' });
    toasts.add({ severity: 'success', summary: 'Package ready' });
    settle();
    const [first, second] = cards().map((c) => c.querySelector<HTMLButtonElement>('.lx-toast-close')!);
    expect(second.getAttribute('aria-label')).toBe('Dismiss');
    second.focus();
    second.click();
    settle();
    expect(document.activeElement).toBe(first);
    vi.advanceTimersByTime(TOAST_FADE_MS);
    settle();
    expect(cards().map((c) => c.textContent!.trim())).toEqual(['Copied']);
    first.click();
    settle();
    expect(document.activeElement).toBe(outside);
    vi.advanceTimersByTime(TOAST_FADE_MS);
    settle();
    expect(cards()).toEqual([]);
  });

  it('runs again for the next message once the stack it was pointing at has emptied', () => {
    const { toasts, settle, cards, stack } = render();
    toasts.add({ severity: 'success', summary: 'Copied' });
    settle();
    stack().dispatchEvent(new Event('pointerenter'));
    cards()[0].querySelector('button')!.click();
    vi.advanceTimersByTime(TOAST_FADE_MS);
    settle();
    toasts.add({ severity: 'success', summary: 'PDF ready' });
    settle();
    vi.advanceTimersByTime(TOAST_LIFE_MS + TOAST_FADE_MS);
    settle();
    expect(cards()).toEqual([]);
  });
});

@Component({ template: '<h2 id="edit-source-title">Edit source</h2><button type="button">Save</button>' })
class EditSource {}

describe('provideToastStack', () => {
  afterEach(() => { document.body.innerHTML = ''; });

  it('mounts the stack under <body>, so a modal dialog leaves its live regions audible', async () => {
    const app = document.body.appendChild(document.createElement('main'));
    TestBed.configureTestingModule({ providers: [provideIcons(SHELL_ICONS), provideToastStack()] });
    const toasts = TestBed.inject(Toasts);
    const stack = document.body.querySelector<HTMLElement>(':scope > lx-toast')!;
    expect(stack.getAttribute('aria-live')).toBe('off');

    // CDK Dialog hides every other child of <body> while a modal is open; the stack is the one it must leave alone.
    TestBed.inject(Dialog).open(EditSource, { ariaModal: true, ariaLabelledBy: 'edit-source-title' });
    TestBed.tick();
    await TestBed.inject(ApplicationRef).whenStable();
    expect(app.getAttribute('aria-hidden')).toBe('true');
    expect(stack.closest('[aria-hidden="true"]')).toBeNull();

    toasts.add({ severity: 'success', summary: 'Source saved' });
    toasts.add({ severity: 'error', summary: 'The source could not be checked' });
    TestBed.tick();
    expect(stack.querySelector('[role="status"]')!.textContent).toContain('Source saved');
    expect(stack.querySelector('[role="alert"]')!.textContent).toContain('The source could not be checked');
  });
});
