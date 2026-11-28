import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { AcademicSourceView, AcademicSync, NewAcademicSource } from './models';

/**
 * The academic export endpoints (AC-2), beside ApiService rather than in it, as RuleSourcesApi is: only the Academic
 * sources view calls them, so they load with its chunk and the initial bundle does not carry them (UX-2).
 */
@Injectable({ providedIn: 'root' })
export class AcademicSourcesApi {
  private readonly http = inject(HttpClient);
  private readonly base = '/api/v1/academic-sources';

  list(): Observable<AcademicSourceView[]> { return this.http.get<AcademicSourceView[]>(this.base); }
  /** Newest first. */
  syncs(id: string, limit: number): Observable<AcademicSync[]> { return this.http.get<AcademicSync[]>(`${this.base}/${id}/syncs`, { params: { limit } }); }
  /** 201: the source is registered; nothing is read until a sync runs. */
  create(body: NewAcademicSource): Observable<AcademicSourceView> { return this.http.post<AcademicSourceView>(this.base, body); }
  /** 202: the sync runs as a job; the list shows its outcome once the source records the attempt. 409 while one is queued or running. */
  sync(id: string): Observable<{ jobId: string }> { return this.http.post<{ jobId: string }>(`${this.base}/${id}/sync`, null); }
  /** Pauses or resumes a source; where it reads from never changes. */
  update(id: string, active: boolean, scheduleMinutes: number): Observable<AcademicSourceView> {
    return this.http.put<AcademicSourceView>(`${this.base}/${id}`, { active, scheduleMinutes });
  }
}
