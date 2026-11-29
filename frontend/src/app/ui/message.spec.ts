import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { Message, MessageSeverity } from './message';

@Component({
  imports: [Message],
  template: `
    <label for="name">Name</label>
    <input id="name" [attr.aria-invalid]="!!problem() || null" [attr.aria-describedby]="problem() ? 'name-error' : null" />
    @if (problem(); as p) { <lx-message id="name-error" [severity]="severity()" size="small" data-testid="message">{{ p }}</lx-message> }
  `,
})
class Field {
  readonly problem = signal<string | null>(null);
  readonly severity = signal<MessageSeverity>('error');
}

function render(): { fixture: ComponentFixture<Field>; el: HTMLElement } {
  const fixture = TestBed.createComponent(Field);
  fixture.detectChanges();
  return { fixture, el: fixture.nativeElement as HTMLElement };
}

describe('Message', () => {
  it('says nothing until there is something to say', () => {
    const { el } = render();
    expect(el.querySelector('lx-message')).toBeNull();
    expect(el.querySelector('input')?.hasAttribute('aria-invalid')).toBe(false);
  });

  it('announces an error at once as an alert, named by the field it is about', () => {
    const { fixture, el } = render();
    fixture.componentInstance.problem.set('Enter a name.');
    fixture.detectChanges();
    const message = el.querySelector('lx-message')!;
    expect(message.getAttribute('role')).toBe('alert');
    expect(message.getAttribute('data-severity')).toBe('error');
    expect(message.textContent?.trim()).toBe('Enter a name.');
    const input = el.querySelector('input')!;
    expect(input.getAttribute('aria-invalid')).toBe('true');
    expect(input.getAttribute('aria-describedby')).toBe(message.id);
  });

  it('announces a notice politely as a status', () => {
    const { fixture, el } = render();
    fixture.componentInstance.severity.set('warn');
    fixture.componentInstance.problem.set('Your session ended.');
    fixture.detectChanges();
    const message = el.querySelector('lx-message')!;
    expect(message.getAttribute('role')).toBe('status');
    expect(message.getAttribute('data-severity')).toBe('warn');
  });

  it('keeps the attributes it is given and marks the small size', () => {
    const { fixture, el } = render();
    fixture.componentInstance.problem.set('Enter a name.');
    fixture.detectChanges();
    const message = el.querySelector('lx-message')!;
    expect(message.getAttribute('data-testid')).toBe('message');
    expect(message.classList).toContain('lx-message');
    expect(message.classList).toContain('lx-message-small');
  });

  it('is plain text: no button, icon or close control of its own', () => {
    const fixture = TestBed.createComponent(Message);
    fixture.componentRef.setInput('severity', 'error');
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    expect(el.children.length).toBe(0);
    expect(el.classList).not.toContain('lx-message-small');
    expect(el.tabIndex).toBe(-1);
  });
});
