import { TestBed } from '@angular/core/testing';
import { providePrimeNG } from 'primeng/config';
import { describe, expect, it } from 'vitest';
import { ApiService } from '../../core/api.service';
import { ProgramContext } from '../../core/program-context';
import { NewRuleVersionDialog } from './new-rule-version';

const ESCAPE = { key: 'Escape', keyCode: 27, bubbles: true, cancelable: true };

async function openDialog() {
  TestBed.configureTestingModule({
    providers: [
      providePrimeNG({}),
      { provide: ApiService, useValue: {} },
      { provide: ProgramContext, useValue: { jurisdictions: () => [], ruleVersions: () => [], program: () => ({ licenseType: 'CLINICAL_MENTAL_HEALTH_COUNSELING' }) } },
    ],
  });
  const fixture = TestBed.createComponent(NewRuleVersionDialog);
  fixture.componentInstance.visible.set(true);
  fixture.detectChanges();
  await fixture.whenStable();
  return fixture;
}

describe('NewRuleVersionDialog', () => {
  it('stays open when Escape reaches the date picker before its calendar has rendered', async () => {
    const fixture = await openDialog();
    const date = document.getElementById('rv-effectiveFrom') as HTMLInputElement;
    expect(date).not.toBeNull();

    // Focus opens the calendar and the key follows in the same task, so the calendar has not been drawn yet: what a slow
    // machine produces. The picker takes the key, and the dialog leaves a key something inside already took (D-651, D-740).
    date.focus();
    date.dispatchEvent(new KeyboardEvent('keydown', ESCAPE));

    expect(fixture.componentInstance.visible()).toBe(true);
  });

  it('closes on Escape pressed in a field that has no overlay', async () => {
    const fixture = await openDialog();
    const label = document.getElementById('rv-label') as HTMLInputElement;

    label.focus();
    label.dispatchEvent(new KeyboardEvent('keydown', ESCAPE));

    expect(fixture.componentInstance.visible()).toBe(false);
  });
});
