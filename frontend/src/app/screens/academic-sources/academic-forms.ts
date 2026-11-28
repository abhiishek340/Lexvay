import { AcademicSourceKind, NewAcademicSource } from '../../core/models';

/**
 * A new academic source as the Add source dialog edits it; the port is text while it is typed. There is no field for a
 * private key: an SFTP source names the server's environment variable that holds its key file's path (AC-2), and the
 * key never passes through the browser.
 */
export interface AcademicSourceForm {
  label: string; kind: AcademicSourceKind; scheduleMinutes: number; dropPath: string;
  host: string; port: string; user: string; remoteDirectory: string; hostKeyFingerprint: string; privateKeyEnv: string;
}
export type AcademicField = keyof AcademicSourceForm;
export type AcademicProblems = Partial<Record<AcademicField, string>>;

/** A nightly drop is the usual case, so a new source runs daily. */
export function emptyAcademicForm(): AcademicSourceForm {
  return { label: '', kind: 'DROP_FOLDER', scheduleMinutes: 1440, dropPath: '', host: '', port: '22', user: '', remoteDirectory: '', hostKeyFingerprint: '', privateKeyEnv: '' };
}

/** CreateAcademicSourceRequest's patterns, so the dialog refuses what the server would, beside the field. */
const HOST = /^[A-Za-z0-9.:-]{1,253}$/;
const USER = /^[A-Za-z0-9._-]{1,64}$/;
const FINGERPRINT = /^SHA256:[A-Za-z0-9+/]{43}$/;
const KEY_ENV = /^LEXVAY_ACADEMIC_KEY_[A-Z0-9_]{1,60}$/;

/**
 * ExportPaths.segments: a relative path written with "/", none of whose segments is empty, "." or "..", without a
 * backslash, a drive letter or a control character.
 */
export function relativePathOk(path: string): boolean {
  if (!path || path.startsWith('/') || path.includes('\\') || /^[A-Za-z]:/.test(path) || /[\u0000-\u001f\u007f]/.test(path)) { return false; }
  return path.split('/').every((segment) => segment !== '' && segment !== '.' && segment !== '..');
}

/**
 * The pinned host key, as `ssh-keygen -l` prints it: "SHA256:" and 43 base64 characters, no padding. An MD5
 * fingerprint (hex pairs) is named as such, since that is the usual mistake.
 */
export function fingerprintProblem(value: string): string | undefined {
  const fingerprint = value.trim();
  if (!fingerprint) { return 'Enter the host key fingerprint of the server.'; }
  if (/^(MD5:)?([0-9a-f]{2}:){15}[0-9a-f]{2}$/i.test(fingerprint)) { return 'This is an MD5 fingerprint. Enter the SHA256 one, as ssh-keygen -l prints it.'; }
  if (!FINGERPRINT.test(fingerprint)) { return 'Enter the fingerprint as ssh-keygen -l prints it: SHA256: and 43 characters.'; }
  return undefined;
}

/** What can be told before asking the server, by the rules it applies; only the chosen kind's fields are checked. */
export function academicProblems(form: AcademicSourceForm): AcademicProblems {
  const problems: AcademicProblems = {};
  const label = form.label.trim();
  if (!label) { problems.label = 'Enter a label.'; } else if (label.length > 150) { problems.label = 'The label is longer than 150 characters.'; }
  if (form.kind === 'DROP_FOLDER') {
    const path = form.dropPath.trim();
    if (!path) { problems.dropPath = 'Enter the folder under the drop root.'; } else if (path.length > 300) { problems.dropPath = 'The folder is longer than 300 characters.'; } else if (!relativePathOk(path)) { problems.dropPath = 'Enter a folder under the drop root, such as registrar/nightly, without a leading / or "..".'; }
    return problems;
  }
  const host = form.host.trim();
  if (!HOST.test(host)) { problems.host = host ? 'Enter a host name or an address, without a scheme or path.' : 'Enter the host.'; }
  const port = Number(form.port.trim());
  if (!/^\d+$/.test(form.port.trim()) || port < 1 || port > 65535) { problems.port = 'Enter a port from 1 to 65535.'; }
  const user = form.user.trim();
  if (!USER.test(user)) { problems.user = user ? 'Use letters, digits, dots, dashes and underscores.' : 'Enter the user name.'; }
  const directory = form.remoteDirectory.trim();
  if (!directory.startsWith('/') || directory.length > 500 || !relativePathOk(directory.slice(1))) { problems.remoteDirectory = 'Enter the directory as an absolute path, such as /exports/catalog.'; }
  const fingerprint = fingerprintProblem(form.hostKeyFingerprint);
  if (fingerprint) { problems.hostKeyFingerprint = fingerprint; }
  if (!KEY_ENV.test(form.privateKeyEnv.trim())) { problems.privateKeyEnv = 'Enter the name of the variable, LEXVAY_ACADEMIC_KEY_ and capitals, digits or underscores.'; }
  return problems;
}

/** The request: only the chosen kind's fields, trimmed; never a key. */
export function toNewAcademicSource(form: AcademicSourceForm): NewAcademicSource {
  const base = { label: form.label.trim(), kind: form.kind, scheduleMinutes: form.scheduleMinutes };
  if (form.kind === 'DROP_FOLDER') { return { ...base, dropPath: form.dropPath.trim() }; }
  return {
    ...base, host: form.host.trim(), port: Number(form.port.trim()), user: form.user.trim(), remoteDirectory: form.remoteDirectory.trim(),
    hostKeyFingerprint: form.hostKeyFingerprint.trim(), privateKeyEnv: form.privateKeyEnv.trim(),
  };
}

/**
 * AcademicSourceService.create's refusals that name a field of the chosen kind: the drop root and the paths it checks
 * (ExportPaths), for a drop folder its folder and for SFTP its directory.
 */
const PATH_REFUSAL = /leaves the export|not a relative path|path is empty/i;
export const ACADEMIC_WORDS: Readonly<Record<AcademicSourceKind, readonly { field: AcademicField; pattern: RegExp }[]>> = {
  DROP_FOLDER: [{ field: 'dropPath', pattern: /drop root|drop folder/i }, { field: 'dropPath', pattern: PATH_REFUSAL }],
  SFTP: [{ field: 'remoteDirectory', pattern: PATH_REFUSAL }],
};
