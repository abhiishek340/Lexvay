import { provideHttpClient } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it } from 'vitest';
import { QueuedObservation } from '../../core/models';
import { ChangeQueue } from './change-queue';

const observation = (n: number, observedAt: string): QueuedObservation =>
  ({ checkId: `check-${n}`, observedAt, documentId: `doc-${n}`, contentHash: `${n}`.repeat(64) });

function render(observations: QueuedObservation[]): HTMLElement {
  const fixture = TestBed.createComponent(ChangeQueue);
  fixture.componentRef.setInput('observations', observations);
  fixture.detectChanges();
  return fixture.nativeElement as HTMLElement;
}

describe('ChangeQueue', () => {
  beforeEach(() => TestBed.configureTestingModule({ providers: [provideHttpClient()] }));

  it('lists the changes kept behind a draft under its heading, oldest first, each with its hash prefix and stored text', () => {
    // The view's order is not the list's: the later observation comes first here.
    const element = render([observation(2, '2026-11-27T09:30:00Z'), observation(1, '2026-11-20T14:00:00Z')]);
    expect(element.querySelector('h3')?.textContent).toBe('Changes kept behind this draft');
    const rows = [...element.querySelectorAll('li')];
    expect(rows).toHaveLength(2);
    expect(rows.map((r) => r.querySelector('time')?.getAttribute('datetime'))).toEqual(['2026-11-20T14:00:00Z', '2026-11-27T09:30:00Z']);
    expect(rows.map((r) => r.querySelector('.lx-mono')?.textContent)).toEqual(['111111111111', '222222222222']);
    const links = rows.map((r) => r.querySelector('a')!);
    expect(links.map((a) => a.getAttribute('href'))).toEqual(['/api/v1/documents/doc-1/file', '/api/v1/documents/doc-2/file']);
    expect(links[0].getAttribute('target')).toBe('_blank');
    expect(links[0].getAttribute('rel')).toBe('noopener noreferrer');
  });

  it('shows nothing when no change waits behind the draft', () => {
    expect(render([]).querySelector('section')).toBeNull();
  });
});
