import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { NewRuleSource, RuleSourceCheck, RuleSourceView, SourceGovernance } from './models';

/**
 * The rule source endpoints (F12, RG-2), as thin as ApiService and beside it rather than in it: only the Sources view
 * calls them, so they load with its chunk and the initial bundle does not carry them (UX-1, D-633).
 */
@Injectable({ providedIn: 'root' })
export class RuleSourcesApi {
  private readonly http = inject(HttpClient);
  private readonly base = '/api/v1/rule-sources';

  list(): Observable<RuleSourceView[]> { return this.http.get<RuleSourceView[]>(this.base); }
  /** Newest first. */
  checks(id: string, limit: number): Observable<RuleSourceCheck[]> { return this.http.get<RuleSourceCheck[]>(`${this.base}/${id}/checks`, { params: { limit } }); }
  /** 201: the source is registered and its first check is queued as a job. */
  create(body: NewRuleSource): Observable<{ id: string; jobId: string }> { return this.http.post<{ id: string; jobId: string }>(this.base, body); }
  /** 202: the fetch runs as a job; the list shows its outcome once it is recorded. */
  check(id: string): Observable<{ jobId: string }> { return this.http.post<{ jobId: string }>(`${this.base}/${id}/check`, null); }
  setActive(id: string, active: boolean): Observable<{ id: string; active: boolean }> {
    return this.http.put<{ id: string; active: boolean }>(`${this.base}/${id}/active`, { active });
  }
  /** Replaces the whole governance; nothing is merged. */
  setGovernance(id: string, body: SourceGovernance): Observable<SourceGovernance> { return this.http.put<SourceGovernance>(`${this.base}/${id}/governance`, body); }
}
