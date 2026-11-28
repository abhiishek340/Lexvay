import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { Program } from './models';

/**
 * Adding a target state (AC-2b), beside ApiService rather than in it, as RuleSourcesApi is: only setup's Readiness step
 * calls it, so it loads with that chunk and the initial bundle does not carry it.
 */
@Injectable({ providedIn: 'root' })
export class ProgramStatesApi {
  private readonly http = inject(HttpClient);

  /** 201 with the program and its states; 409 if the state is a target already. Add-only: there is no removal. */
  add(programId: string, jurisdiction: string): Observable<Program> {
    return this.http.post<Program>(`/api/v1/programs/${programId}/jurisdictions`, { jurisdiction });
  }
}
