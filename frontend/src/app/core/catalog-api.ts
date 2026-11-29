import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { AuditEntry, EvidenceManifest, Proposal, ProposalDecisionBody } from './models';

/** What one reading of a catalog document stored, from its audit entry: proposals stored and quotes not found on the page. */
export interface ReadingCounts { readonly proposed: number; readonly dropped: number }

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

  /**
   * The counts of a finished reading. The job's own view carries no result, so they are read from the reading's audit entry
   * (ACADEMIC_FACTS_PROPOSED on the document, with the job's id; D-613), through the audit list every role may read. Null
   * when the entry is not among the document's latest readings.
   */
  readingCounts(documentId: string, jobId: string): Observable<ReadingCounts | null> {
    const filters = { action: 'ACADEMIC_FACTS_PROPOSED', entityType: 'document', entityId: documentId };
    return this.http.get<AuditEntry[]>(`${this.base}/audit`, { params: { ...filters, limit: 20, offset: 0 } }).pipe(map((entries) => {
      const detail = entries.find((e) => e.detail['jobId'] === jobId)?.detail;
      return detail && typeof detail['proposed'] === 'number' && typeof detail['dropped'] === 'number'
        ? { proposed: detail['proposed'], dropped: detail['dropped'] } : null;
    }));
  }
}
