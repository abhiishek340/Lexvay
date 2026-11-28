import { describe, expect, it } from 'vitest';
import { ACADEMIC_WORDS, AcademicSourceForm, academicProblems, emptyAcademicForm, fingerprintProblem, relativePathOk, toNewAcademicSource } from './academic-forms';
import { problemFieldOf } from '../../core/problem-field';

const FINGERPRINT = 'SHA256:nThbg6kXUpJWGl7E1IGOCspRomTxdCARLviKw6E5SY8';

const sftp = (over: Partial<AcademicSourceForm> = {}): AcademicSourceForm => ({
  ...emptyAcademicForm(), label: 'Registrar SFTP', kind: 'SFTP', host: 'sftp.registrar.example', port: '22', user: 'lexvay', remoteDirectory: '/exports',
  hostKeyFingerprint: FINGERPRINT, privateKeyEnv: 'LEXVAY_ACADEMIC_KEY_REGISTRAR', ...over,
});

describe('the host key fingerprint', () => {
  it('takes the SHA256 fingerprint as ssh-keygen -l prints it', () => {
    expect(fingerprintProblem(FINGERPRINT)).toBeUndefined();
    expect(fingerprintProblem(`  ${FINGERPRINT} `)).toBeUndefined();
  });

  it('refuses an empty, short, padded or MD5 fingerprint, and says which', () => {
    expect(fingerprintProblem('')).toBe('Enter the host key fingerprint of the server.');
    expect(fingerprintProblem('SHA256:short')).toMatch(/SHA256: and 43 characters/);
    expect(fingerprintProblem(`${FINGERPRINT}=`)).toMatch(/SHA256: and 43 characters/);
    expect(fingerprintProblem('nThbg6kXUpJWGl7E1IGOCspRomTxdCARLviKw6E5SY8')).toMatch(/SHA256: and 43 characters/);
    expect(fingerprintProblem('MD5:16:27:ac:a5:76:28:2d:36:63:1b:56:4d:eb:df:a6:48')).toMatch(/MD5/);
    expect(fingerprintProblem('16:27:ac:a5:76:28:2d:36:63:1b:56:4d:eb:df:a6:48')).toMatch(/MD5/);
  });
});

describe('the Add source form', () => {
  it('accepts a drop folder under the drop root and sends only its folder', () => {
    const form = { ...emptyAcademicForm(), label: ' Registrar export ', dropPath: 'registrar/nightly' };
    expect(academicProblems(form)).toEqual({});
    expect(toNewAcademicSource(form)).toEqual({ label: 'Registrar export', kind: 'DROP_FOLDER', scheduleMinutes: 1440, dropPath: 'registrar/nightly' });
  });

  it('refuses a folder that leaves the drop root, as ExportPaths does', () => {
    for (const path of ['/etc', '../outside', 'a//b', 'a/./b', 'a\\b', 'C:/x']) { expect(relativePathOk(path), path).toBe(false); }
    expect(academicProblems({ ...emptyAcademicForm(), label: 'x', dropPath: '../outside' }).dropPath).toMatch(/under the drop root/);
    expect(academicProblems({ ...emptyAcademicForm(), label: '' })).toEqual({ label: 'Enter a label.', dropPath: 'Enter the folder under the drop root.' });
  });

  it('accepts an SFTP account with its pinned key and the name of the key variable, and never a key', () => {
    expect(academicProblems(sftp())).toEqual({});
    const body = toNewAcademicSource(sftp({ port: '2222' }));
    expect(body).toEqual({
      label: 'Registrar SFTP', kind: 'SFTP', scheduleMinutes: 1440, host: 'sftp.registrar.example', port: 2222, user: 'lexvay', remoteDirectory: '/exports',
      hostKeyFingerprint: FINGERPRINT, privateKeyEnv: 'LEXVAY_ACADEMIC_KEY_REGISTRAR',
    });
    expect(Object.keys(body).some((key) => /private(?!KeyEnv)|secret|password/i.test(key))).toBe(false);
  });

  it('checks every SFTP field by the rules the server applies', () => {
    const problems = academicProblems(sftp({
      host: 'sftp://x', port: '70000', user: 'a b', remoteDirectory: 'exports', hostKeyFingerprint: 'x', privateKeyEnv: 'HOME',
    }));
    expect(Object.keys(problems).sort()).toEqual(['host', 'hostKeyFingerprint', 'port', 'privateKeyEnv', 'remoteDirectory', 'user']);
    expect(academicProblems(sftp({ remoteDirectory: '/' })).remoteDirectory).toBeDefined();
  });

  it('puts a refusal about the drop root beside the folder, and others above the form', () => {
    expect(problemFieldOf('No drop root is configured on this server, so a drop folder cannot be added', ACADEMIC_WORDS.DROP_FOLDER)).toBe('dropPath');
    expect(problemFieldOf('The path "a/../b" leaves the export or is not normalized', ACADEMIC_WORDS.SFTP)).toBe('remoteDirectory');
    expect(problemFieldOf('Invalid request content.', ACADEMIC_WORDS.SFTP)).toBeNull();
  });
});
