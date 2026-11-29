import { CdkTextareaAutosize } from '@angular/cdk/text-field';
import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { FormsModule } from '@angular/forms';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import { SkeletonRows } from './skeleton-rows';

/**
 * The static primitives (D-736 to D-738): classes on native elements, so the platform gives them their keyboard, their
 * form behaviour and their disabled state. Each is checked twice: its markup behaves on a real form (focus, submission,
 * ngModel, aria-invalid, disabled), and its stylesheet draws the states DESIGN.md asks for, from the tokens only. The
 * end-to-end suite runs them on every screen under axe.
 */

/** The selectors of one rule, split on the commas between them and not on those inside :is() or :not(). */
function selectors(list: string): string[] {
  const out: string[] = [];
  let depth = 0;
  let current = '';
  for (const ch of list) {
    if (ch === ',' && depth === 0) { out.push(current); current = ''; continue; }
    depth += ch === '(' ? 1 : ch === ')' ? -1 : 0;
    current += ch;
  }
  return [...out, current].map((s) => s.trim().replace(/\s+/g, ' '));
}

/** What a selector declares in one of ui/'s stylesheets, every rule that names it merged in source order. */
function stylesheet(name: string): (selector: string) => Record<string, string> {
  const css = readFileSync(resolve(process.cwd(), 'src', 'app', 'ui', name), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
  const rules = new Map<string, Record<string, string>>();
  for (const [, list, body] of css.matchAll(/([^{}]+)\{([^{}]*)\}/g)) {
    const declared = Object.fromEntries(body.split(';').map((d) => d.trim()).filter(Boolean)
      .map((d) => [d.slice(0, d.indexOf(':')).trim(), d.slice(d.indexOf(':') + 1).trim()]));
    for (const selector of selectors(list)) { rules.set(selector, { ...rules.get(selector), ...declared }); }
  }
  return (selector) => {
    const rule = rules.get(selector);
    if (!rule) { throw new Error(`${name} has no rule for ${selector}`); }
    return rule;
  };
}

describe('lx-btn', () => {
  @Component({
    imports: [FormsModule],
    template: `
      <form (ngSubmit)="submitted.set(submitted() + 1)">
        <button type="submit" class="lx-btn lx-btn-lg" [disabled]="busy()" [attr.aria-busy]="busy()">Save</button>
        <button type="button" class="lx-btn lx-btn-outlined" (click)="cancelled.set(true)">Cancel</button>
        <button type="button" class="lx-btn lx-btn-text" aria-label="Copy hash"><svg aria-hidden="true"></svg></button>
        <a class="lx-btn lx-btn-outlined" href="/audit.csv" download>Download CSV</a>
      </form>
    `,
  })
  class Buttons {
    readonly busy = signal(false);
    readonly submitted = signal(0);
    readonly cancelled = signal(false);
  }

  function render() {
    const fixture = TestBed.createComponent(Buttons);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    const [save, cancel, copy] = [...el.querySelectorAll('button')];
    return { fixture, el, save, cancel, copy, link: el.querySelector('a')! };
  }
  const rule = stylesheet('button.css');

  it('is a native button in the tab order, named by its words or its label, and submits its form', () => {
    const { fixture, save, cancel, copy } = render();
    for (const button of [save, cancel, copy]) {
      expect(button.tabIndex).toBe(0);
      button.focus();
      expect(document.activeElement).toBe(button);
    }
    expect(save.textContent?.trim()).toBe('Save');
    expect(copy.getAttribute('aria-label')).toBe('Copy hash');
    save.click();
    cancel.click();
    expect(fixture.componentInstance.submitted()).toBe(1);
    expect(fixture.componentInstance.cancelled()).toBe(true);
  });

  it('while busy is disabled and says so: it cannot be pressed or focused', () => {
    const { fixture, save } = render();
    fixture.componentInstance.busy.set(true);
    fixture.detectChanges();
    expect(save.disabled).toBe(true);
    expect(save.getAttribute('aria-busy')).toBe('true');
    save.click();
    save.focus();
    expect(fixture.componentInstance.submitted()).toBe(0);
    expect(document.activeElement).not.toBe(save);
  });

  it('on a link stays a link with its address', () => {
    const { link } = render();
    expect(link.getAttribute('href')).toBe('/audit.csv');
    expect(link.hasAttribute('download')).toBe(true);
    expect(link.getAttribute('role')).toBeNull();
  });

  it('is 32 px of 13/500 Inter with 12 px padding, and 36 px for the screen\'s one primary action', () => {
    expect(rule('.lx-btn')).toMatchObject({
      'min-height': '32px', padding: '5px 12px', 'font-family': 'var(--lx-font-sans)', 'font-size': '13px', 'line-height': '20px',
      'font-weight': '500', 'font-variant-numeric': 'normal', 'border-radius': 'var(--lx-r-control)', gap: '8px', 'white-space': 'nowrap',
    });
    expect(rule('.lx-btn-lg')).toEqual({ 'min-height': '36px', padding: '7px 14px' });
  });

  it('draws each variant from the tokens, and darkens under the pointer only when enabled', () => {
    expect(rule('.lx-btn')).toMatchObject({ color: 'var(--lx-paper)', background: 'var(--lx-ink)', border: '1px solid var(--lx-ink)' });
    expect(rule('.lx-btn:not(:disabled):is(:hover, :active)')).toEqual({ background: 'var(--lx-ink-hover)', 'border-color': 'var(--lx-ink-hover)' });
    expect(rule('.lx-btn-outlined')).toEqual({ color: 'var(--lx-ink)', background: 'transparent', 'border-color': 'var(--lx-line-strong)' });
    expect(rule('.lx-btn-secondary')).toMatchObject({ background: 'var(--lx-surface)', 'border-color': 'var(--lx-line-strong)' });
    expect(rule('.lx-btn-outlined:not(:disabled):is(:hover, :active)')).toMatchObject({ background: 'var(--lx-sunken)' });
    expect(rule('.lx-btn-text')).toEqual({ color: 'var(--lx-ink)', background: 'transparent', 'border-color': 'transparent' });
    expect(rule('.lx-btn-text:not(:disabled):is(:hover, :active)')).toMatchObject({ background: 'var(--lx-sunken)' });
    expect(rule('.lx-btn-link')).toMatchObject({ color: 'var(--lx-accent)', background: 'transparent' });
    expect(rule('.lx-btn-link:not(:disabled):is(:hover, :active)')).toMatchObject({ 'text-decoration': 'underline' });
    expect(rule('.lx-btn-danger')).toEqual({ color: 'var(--lx-missing)' });
  });

  it('is dimmed when disabled, and leaves its focus ring to the one every element draws', () => {
    expect(rule('.lx-btn:disabled')).toEqual({ cursor: 'default', opacity: '.6' });
    const css = readFileSync(resolve(process.cwd(), 'src', 'app', 'ui', 'button.css'), 'utf8');
    expect(css).not.toMatch(/\boutline(-[a-z]+)?\s*:/);
    expect(readFileSync(resolve(process.cwd(), 'src', 'styles.css'), 'utf8')).toMatch(/:focus-visible \{ outline: 2px solid var\(--lx-accent\); outline-offset: 2px; \}/);
  });
});

describe('lx-input', () => {
  @Component({
    imports: [FormsModule, CdkTextareaAutosize],
    template: `
      <label for="name">Name</label>
      <input class="lx-input" id="name" name="name" [(ngModel)]="name" [disabled]="locked()"
             [attr.aria-invalid]="!!problem() || null" [attr.aria-describedby]="problem() ? 'name-error' : null" />
      @if (problem(); as p) { <p id="name-error">{{ p }}</p> }
      <label for="note">Note</label>
      <textarea class="lx-input" id="note" name="note" rows="2" cdkTextareaAutosize [(ngModel)]="note"></textarea>
    `,
  })
  class Fields {
    name = 'Dana';
    note = '';
    readonly problem = signal<string | null>(null);
    readonly locked = signal(false);
  }

  async function render() {
    const fixture = TestBed.createComponent(Fields);
    fixture.detectChanges();
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    return { fixture, input: el.querySelector('input')!, textarea: el.querySelector('textarea')! };
  }
  const rule = stylesheet('input.css');

  it('is named by its label, takes the keyboard, and writes what is typed to the model and back', async () => {
    const { fixture, input } = await render();
    expect(input.labels?.[0].textContent).toBe('Name');
    input.focus();
    expect(document.activeElement).toBe(input);
    expect(input.value).toBe('Dana');
    input.value = 'Dana Whitfield';
    input.dispatchEvent(new Event('input'));
    expect(fixture.componentInstance.name).toBe('Dana Whitfield');
    fixture.componentInstance.name = 'Sam';
    fixture.detectChanges();
    await fixture.whenStable();
    expect(input.value).toBe('Sam');
  });

  it('says it is invalid with aria-invalid and names its message, and drops both once it is not', async () => {
    const { fixture, input } = await render();
    fixture.componentInstance.problem.set('Enter a name.');
    fixture.detectChanges();
    expect(input.getAttribute('aria-invalid')).toBe('true');
    expect(input.getAttribute('aria-describedby')).toBe('name-error');
    fixture.componentInstance.problem.set(null);
    fixture.detectChanges();
    expect(input.hasAttribute('aria-invalid')).toBe(false);
    expect(input.hasAttribute('aria-describedby')).toBe(false);
  });

  it('when disabled takes no focus', async () => {
    const { fixture, input } = await render();
    fixture.componentInstance.locked.set(true);
    fixture.detectChanges();
    await fixture.whenStable();
    expect(input.disabled).toBe(true);
    input.focus();
    expect(document.activeElement).not.toBe(input);
  });

  it('grows a textarea with its text through the CDK', async () => {
    const { textarea } = await render();
    expect(textarea.classList).toContain('cdk-textarea-autosize');
    expect(rule('textarea.lx-input.cdk-textarea-autosize')).toMatchObject({ 'box-sizing': 'content-box', overflow: 'hidden' });
  });

  it('is a 32 px field on surface with a 3:1 border, darker under the pointer, accent in focus, missing when invalid', () => {
    expect(rule('.lx-input')).toMatchObject({
      'min-height': '32px', padding: '5px 12px', 'font-size': '13px', 'line-height': '20px', 'font-variant-numeric': 'normal', width: '100%',
      background: 'var(--lx-surface)', border: '1px solid var(--lx-line-control)', 'border-radius': 'var(--lx-r-control)', color: 'var(--lx-ink)',
    });
    expect(rule('.lx-input:enabled:hover')).toEqual({ 'border-color': 'var(--lx-ink-2)' });
    expect(rule('.lx-input:enabled:focus')).toEqual({ 'border-color': 'var(--lx-accent)' });
    expect(rule(".lx-input[aria-invalid='true']")).toEqual({ 'border-color': 'var(--lx-missing)' });
    expect(rule('.lx-input:disabled')).toEqual({ background: 'var(--lx-sunken)', color: 'var(--lx-ink-2)' });
    expect(rule('.lx-input::placeholder')).toMatchObject({ color: 'var(--lx-ink-2)' });
  });

  it('keeps a field\'s text clear of the icon inside it', () => {
    expect(rule('.lx-icon-field')).toEqual({ position: 'relative', display: 'block' });
    expect(rule('.lx-input-icon')).toMatchObject({ position: 'absolute', top: '50%', 'margin-top': '-8px', color: 'var(--lx-ink-2)' });
    expect(rule('.lx-icon-field > .lx-input-icon:first-child')).toEqual({ 'inset-inline-start': '12px' });
    expect(rule('.lx-icon-field > input:not(:first-child)')).toEqual({ 'padding-inline-start': '40px' });
    expect(rule('.lx-icon-field > input:not(:last-child)')).toEqual({ 'padding-inline-end': '40px' });
  });
});

describe('lx-radio', () => {
  @Component({
    imports: [FormsModule],
    template: `
      <fieldset>
        <legend>Outcome</legend>
        @for (o of outcomes; track o) {
          <label [for]="'o-' + o"><input type="radio" class="lx-radio" [id]="'o-' + o" name="outcome" [value]="o" [(ngModel)]="outcome"
                 [disabled]="o === 'C' && lockC()" [attr.aria-invalid]="invalid() || null" />{{ o }}</label>
        }
      </fieldset>
    `,
  })
  class Radios {
    readonly outcomes = ['A', 'B', 'C'];
    outcome: string | null = 'A';
    readonly lockC = signal(true);
    readonly invalid = signal(false);
  }

  async function render() {
    const fixture = TestBed.createComponent(Radios);
    fixture.detectChanges();
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    return { fixture, radios: [...el.querySelectorAll<HTMLInputElement>('input')], labels: [...el.querySelectorAll('label')] };
  }
  const rule = stylesheet('radio.css');

  it('is one group of native radios: the model checks one, and choosing another by its label writes it back', async () => {
    const { fixture, radios, labels } = await render();
    expect(radios.map((r) => r.type)).toEqual(['radio', 'radio', 'radio']);
    expect(new Set(radios.map((r) => r.name))).toEqual(new Set(['outcome']));
    expect(radios.map((r) => r.checked)).toEqual([true, false, false]);
    labels[1].click();
    expect(radios.map((r) => r.checked)).toEqual([false, true, false]);
    expect(fixture.componentInstance.outcome).toBe('B');
    expect(radios[1].labels?.[0].textContent).toBe('B');
  });

  it('cannot be chosen while disabled', async () => {
    const { fixture, radios } = await render();
    expect(radios[2].disabled).toBe(true);
    radios[2].click();
    expect(radios[2].checked).toBe(false);
    expect(fixture.componentInstance.outcome).toBe('A');
  });

  it('says it is invalid with aria-invalid, and draws its border in missing', async () => {
    const { fixture, radios } = await render();
    fixture.componentInstance.invalid.set(true);
    fixture.detectChanges();
    expect(radios.every((r) => r.getAttribute('aria-invalid') === 'true')).toBe(true);
    expect(rule(".lx-radio[aria-invalid='true']")).toEqual({ 'border-color': 'var(--lx-missing)' });
  });

  it('is an 18 px ink-2 ring that fills with ink around a 10 px paper dot when chosen', () => {
    expect(rule('.lx-radio')).toMatchObject({
      appearance: 'none', width: '18px', height: '18px', border: '1px solid var(--lx-ink-2)', 'border-radius': '50%', background: 'var(--lx-surface)',
    });
    // 18 px less the 1 px border and a 3 px inset of ink on each side leaves the 10 px dot of paper.
    expect(rule('.lx-radio:checked')).toEqual({ 'border-color': 'var(--lx-ink)', background: 'var(--lx-paper)', 'box-shadow': 'inset 0 0 0 3px var(--lx-ink)' });
    expect(rule('.lx-radio:enabled:hover')).toEqual({ 'border-color': 'var(--lx-ink)' });
    expect(rule('.lx-radio:disabled')).toMatchObject({ background: 'var(--lx-sunken)', 'border-color': 'var(--lx-line-control)' });
    expect(rule('.lx-radio:checked:disabled')).toEqual({ background: 'var(--lx-ink-2)', 'box-shadow': 'inset 0 0 0 3px var(--lx-sunken)' });
  });
});

describe('lx-skeleton', () => {
  const rule = stylesheet('skeleton.css');

  it('stands for rows as bars hidden from assistive technology, inside one named, busy status', () => {
    const fixture = TestBed.createComponent(SkeletonRows);
    fixture.componentRef.setInput('label', 'Loading the audit trail');
    fixture.componentRef.setInput('rows', 3);
    fixture.componentRef.setInput('height', 48);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    expect(el.getAttribute('role')).toBe('status');
    expect(el.getAttribute('aria-busy')).toBe('true');
    expect(el.getAttribute('aria-label')).toBe('Loading the audit trail');
    const bars = [...el.querySelectorAll<HTMLElement>('.lx-skeleton')];
    expect(bars.map((b) => [b.getAttribute('aria-hidden'), b.style.height])).toEqual([['true', '48px'], ['true', '48px'], ['true', '48px']]);
    expect(el.querySelector('[tabindex]')).toBeNull();
  });

  it('is a sunken bar that fills its line, with no shimmer', () => {
    expect(rule('.lx-skeleton')).toEqual({
      display: 'block', width: '100%', height: '1rem', 'border-radius': '4px', background: 'var(--lx-sunken)',
    });
  });
});
