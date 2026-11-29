import { Component, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { NgIcon } from '@ng-icons/core';
import { firstValueFrom } from 'rxjs';
import { ApiService } from '../core/api.service';
import { licenseLabel } from '../core/labels';
import { Program } from '../core/models';
import { problemDetail } from '../core/problem';
import { SessionService } from '../core/session.service';
import { Message } from '../ui/message';

/** Lists the programs; the landing guard has already sent anyone with a single program to its overview. */
@Component({
  selector: 'lx-home',
  imports: [RouterLink, NgIcon, Message],
  template: `
    <div class="lx-page">
      <header class="lx-page-header">
        <div><h1>Programs</h1></div>
        @if (session.canSetUp()) {
          <a class="lx-btn" routerLink="/programs/new">New program</a>
        }
      </header>
      @if (error(); as e) {
        <lx-message severity="error">{{ e }}</lx-message>
      } @else if (programs(); as list) {
        @if (list.length === 0) {
          <p class="lx-muted">No programs yet.</p>
        } @else {
          <ul class="lx-programs">
            @for (p of list; track p.id) {
              <li>
                <a [routerLink]="['/programs', p.id, 'overview']">{{ p.name }}</a>
                <span class="lx-muted">{{ license(p) }} · catalog year {{ p.catalogYear }}</span>
                <ng-icon name="phosphorArrowRight" size="16" aria-hidden="true" />
              </li>
            }
          </ul>
        }
      } @else {
        <div class="lx-loading" role="status" aria-busy="true" aria-label="Loading programs"><span class="lx-skeleton" aria-hidden="true" style="width: 24rem; height: 2.5rem"></span><span class="lx-skeleton" aria-hidden="true" style="width: 20rem; height: 2.5rem"></span></div>
      }
    </div>
  `,
  styles: `
    .lx-programs { list-style: none; padding: 0; margin: 0; max-width: 720px; border-top: 1px solid var(--p-lx-line); }
    .lx-programs li { display: flex; gap: 12px; align-items: center; padding: 12px 0; border-bottom: 1px solid var(--p-lx-line); }
    .lx-programs a { font-weight: 500; }
    .lx-programs span { flex: 1; }
    .lx-loading { display: flex; flex-direction: column; gap: 8px; }
  `,
})
export class Home {
  private readonly api = inject(ApiService);
  readonly session = inject(SessionService);
  readonly programs = signal<Program[] | null>(null);
  readonly error = signal<string | null>(null);
  readonly license = licenseLabel;

  constructor() {
    firstValueFrom(this.api.programs()).then((list) => this.programs.set(list))
      .catch((e: unknown) => this.error.set(problemDetail(e, 'The programs could not be loaded.')));
  }
}
