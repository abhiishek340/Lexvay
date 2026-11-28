import { DatePipe, formatDate } from '@angular/common';
import { Component, computed, inject, input, output, signal } from '@angular/core';
import { ButtonDirective, ButtonLabel } from 'primeng/button';
import { Message } from 'primeng/message';
import { Tab, TabList, TabPanel, TabPanels, Tabs } from 'primeng/tabs';
import { licenseLabel } from '../../core/labels';
import { RuleVersionView, UserSummary } from '../../core/models';
import { ProgramContext } from '../../core/program-context';
import { SessionService } from '../../core/session.service';
import { ruleVersionStatus } from '../../core/rules';
import { DocumentViewer } from '../../shared/document-viewer/document-viewer';
import { ChangeQueue } from './change-queue';
import { RecordStatusDialog } from './record-status';
import { RequirementsPanel } from './requirements-panel';
import { RULE_STATUS } from './rule-status';
import { RuleCompare } from './rule-compare';
import { legalFacts } from './rule-status-form';
import { StatusMark } from '../../ui/status-mark';

/** A finished operation, for the screen's live region and toast. */
export interface Notice { summary: string; detail: string; severity?: 'success' | 'info' | 'warn' | 'error' }

type DetailTab = 'requirements' | 'text' | 'compare';

/** One rule version: what it is, where it stands, and its three tabs. */
@Component({
  selector: 'lx-rule-version-detail',
  imports: [DatePipe, ButtonDirective, ButtonLabel, Message, Tab, TabList, TabPanel, TabPanels, Tabs, StatusMark, DocumentViewer, ChangeQueue, RecordStatusDialog, RequirementsPanel,
    RuleCompare],
  templateUrl: './rule-version-detail.html',
  styleUrl: './rule-version-detail.css',
})
export class RuleVersionDetail {
  private readonly context = inject(ProgramContext);
  private readonly session = inject(SessionService);
  readonly version = input.required<RuleVersionView>();
  readonly all = input.required<readonly RuleVersionView[]>();
  readonly users = input.required<readonly UserSummary[]>();
  readonly notice = output<Notice>();
  /** The version's list or approval changed on the server; the screen fetches the versions again. */
  readonly changed = output<void>();

  readonly tab = signal<DetailTab>('requirements');
  readonly status = computed(() => ruleVersionStatus(this.version(), this.all()));
  readonly statusView = computed(() => RULE_STATUS[this.status()]);
  readonly jurisdictionName = computed(() => this.context.jurisdictionName(this.version().jurisdiction));
  readonly license = computed(() => licenseLabel(this.version()));
  /** The legal position under the title; "Text observed" is when the monitor acquired the text (null for an upload). */
  readonly facts = computed(() => {
    const v = this.version();
    return legalFacts(v, v.observedAt ? formatDate(v.observedAt, 'yyyy-MM-dd', 'en-US') : null);
  });
  /** Recording a status is for reviewers and administrators (POST /rule-versions/{id}/status). */
  readonly canRecordStatus = computed(() => ['REVIEWER', 'ADMIN'].includes(this.session.user()?.role ?? ''));
  readonly statusOpen = signal(false);
  readonly approverName = computed(() => {
    const approval = this.version().approval;
    return approval ? (this.users().find((u) => u.id === approval.by)?.displayName ?? 'a former user') : null;
  });

  statusRecorded(): void {
    this.notice.emit({ summary: 'Status recorded', detail: 'The new legal status and dates are appended; the earlier ones stay in the audit trail.' });
    this.changed.emit();
  }

  /** The dialog has closed: focus goes back to its button. */
  statusClosed(): void {
    requestAnimationFrame(() => document.getElementById('record-status')?.focus());
  }

  selectTab(value: string | number | undefined): void {
    if (value === 'requirements' || value === 'text' || value === 'compare') { this.tab.set(value); }
  }
}
