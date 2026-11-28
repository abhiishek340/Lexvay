import { AccessStatus, AuthorityClass, NewRuleSource, SourceGovernance } from '../../../core/models';

/** A list typed one entry per line: each line trimmed, blank lines dropped, the order kept. */
export function parseLines(text: string): string[] {
  return text.split(/\r?\n/).map((line) => line.trim()).filter((line) => line.length > 0);
}

/** The governance as the dialog edits it: each list as the text of a textarea, one entry per line. */
export interface GovernanceForm {
  authorityClass: AuthorityClass;
  allowedHosts: string;
  allowedPathPrefixes: string;
  expectedIdentifiers: string;
  accessStatus: AccessStatus;
  accessNote: string;
  ownerUserId: string | null;
}

export type GovernanceField = keyof GovernanceForm;
export type Problems<F extends string> = Partial<Record<F, string>>;

export function governanceForm(g: SourceGovernance): GovernanceForm {
  return {
    authorityClass: g.authorityClass, allowedHosts: g.allowedHosts.join('\n'), allowedPathPrefixes: g.allowedPathPrefixes.join('\n'),
    expectedIdentifiers: g.expectedIdentifiers.join('\n'), accessStatus: g.accessStatus, accessNote: g.accessNote ?? '', ownerUserId: g.ownerUserId,
  };
}

/** GovernanceRequest's limits: at most 20 entries a list, a host name or IP literal without port, a path from "/". */
const MAX_ENTRIES = 20;
const HOST = /^([A-Za-z0-9.-]+|\[[0-9A-Fa-f:.]+\])$/;
const PATH = /^\/\S*$/;

function listProblem(entries: string[], what: string, maxLength: number, valid: (entry: string) => boolean, wrong: string): string | undefined {
  if (entries.length > MAX_ENTRIES) { return `List at most ${MAX_ENTRIES} ${what}.`; }
  const bad = entries.find((e) => e.length > maxLength || !valid(e));
  if (bad === undefined) { return undefined; }
  return bad.length > maxLength ? `"${bad.slice(0, 40)}…" is longer than ${maxLength} characters.` : `"${bad}" ${wrong}`;
}

/** What can be told before asking the server, by the same rules it applies. */
export function governanceProblems(form: GovernanceForm): Problems<GovernanceField> {
  const problems: Problems<GovernanceField> = {};
  const hosts = parseLines(form.allowedHosts);
  const hostProblem = hosts.length === 0 ? 'List at least one host, one per line.'
    : listProblem(hosts, 'hosts', 255, (h) => HOST.test(h), 'is not a host name: leave out the scheme, path and port.');
  if (hostProblem) { problems.allowedHosts = hostProblem; }
  const pathProblem = listProblem(parseLines(form.allowedPathPrefixes), 'path prefixes', 500, (p) => PATH.test(p), 'must start with / and contain no spaces.');
  if (pathProblem) { problems.allowedPathPrefixes = pathProblem; }
  const idProblem = listProblem(parseLines(form.expectedIdentifiers), 'identifiers', 200, () => true, '');
  if (idProblem) { problems.expectedIdentifiers = idProblem; }
  if (form.accessNote.length > 2000) { problems.accessNote = 'The note is longer than 2 000 characters.'; }
  return problems;
}

export function toGovernance(form: GovernanceForm): SourceGovernance {
  const note = form.accessNote.trim();
  return {
    authorityClass: form.authorityClass, allowedHosts: parseLines(form.allowedHosts), allowedPathPrefixes: parseLines(form.allowedPathPrefixes),
    expectedIdentifiers: parseLines(form.expectedIdentifiers), accessStatus: form.accessStatus, accessNote: note || null, ownerUserId: form.ownerUserId,
  };
}

/** The new source as the Add source dialog edits it; the interval is one of INTERVALS. */
export interface SourceForm { jurisdictionCode: string | null; licenseType: string; label: string; url: string; checkIntervalHours: number }
export type SourceField = keyof SourceForm;

export function emptySourceForm(jurisdictionCode: string | null, licenseType: string): SourceForm {
  return { jurisdictionCode, licenseType, label: '', url: '', checkIntervalHours: 168 };
}

/** CreateRuleSourceRequest's rules: a state, a license type of at most 100 characters, a label of 150, an http(s) address. */
export function sourceProblems(form: SourceForm): Problems<SourceField> {
  const problems: Problems<SourceField> = {};
  if (!form.jurisdictionCode) { problems.jurisdictionCode = 'Choose a state.'; }
  const license = form.licenseType.trim();
  if (!license) { problems.licenseType = 'Enter the license type.'; } else if (license.length > 100) { problems.licenseType = 'The license type is longer than 100 characters.'; }
  const label = form.label.trim();
  if (!label) { problems.label = 'Enter a label.'; } else if (label.length > 150) { problems.label = 'The label is longer than 150 characters.'; }
  const url = form.url.trim();
  if (!/^https?:\/\/\S+$/.test(url)) { problems.url = 'Enter the address of the page, starting with https:// or http://.'; } else if (url.length > 2000) { problems.url = 'The address is longer than 2 000 characters.'; }
  return problems;
}

export function toNewRuleSource(form: SourceForm): NewRuleSource {
  return {
    jurisdictionCode: form.jurisdictionCode ?? '', licenseType: form.licenseType.trim(), label: form.label.trim(), url: form.url.trim(),
    checkIntervalHours: form.checkIntervalHours,
  };
}

/** RuleSourceService.updateGovernance's refusals. */
export const GOVERNANCE_WORDS: readonly { field: GovernanceField; pattern: RegExp }[] = [
  { field: 'allowedHosts', pattern: /allowed hosts/i },
  { field: 'allowedPathPrefixes', pattern: /allowed paths/i },
  { field: 'ownerUserId', pattern: /owner/i },
];

/** RuleSourceService.create's refusals: the address policy (SsrfGuard) and an unknown state. */
export const SOURCE_WORDS: readonly { field: SourceField; pattern: RegExp }[] = [
  { field: 'jurisdictionCode', pattern: /jurisdiction/i },
  { field: 'url', pattern: /\bhost\b|address|http and https/i },
];
