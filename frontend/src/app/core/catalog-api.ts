import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { EvidenceManifest, Proposal, ProposalDecisionBody } from './models';

/**
 * The catalog proposal endpoints (AC-3), beside ApiService rather than in it, as ProgramStatesApi is: only setup's Catalog
 * step calls them, so they load with that chunk and the initial bundle does not carry them (UX-3).
 */
@Injectable({ providedIn: 'root' })
export class CatalogApi {
  private readonly http = inject(HttpClient);
  private readonly base = '/api/v1';

  /** 202 with the job that reads the document; 409 while its text has not been read. */
  propose(programId: string, documentId: string): Observable<{ jobId: string }> {
    return this.http.post<{ jobId: string }>(`${this.base}/programs/${programId}/catalog-documents/${documentId}/propose`, null);
  }

  proposals(programId: string): Observable<Proposal[]> {
    return this.http.get<Proposal[]>(`${this.base}/programs/${programId}/proposals`);
  }

  /** The proposal as decided; 409 with the server's sentence when it conflicts with what the program records, and nothing changes. */
  decide(proposalId: string, body: ProposalDecisionBody): Observable<Proposal> {
    return this.http.post<Proposal>(`${this.base}/proposals/${proposalId}/decision`, body);
  }

  manifest(programId: string): Observable<EvidenceManifest> {
    return this.http.get<EvidenceManifest>(`${this.base}/programs/${programId}/evidence-manifest`);
  }
}
