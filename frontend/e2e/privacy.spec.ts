import { Locator, Page } from '@playwright/test';
import { ADMIN, ATTESTATION, CATALOG_PROGRAM, JORDAN, expect, expectAccessible, openSetupStep, signInAs, test } from './support';

/*
 * The privacy screen in Program setup (PRIV-1). An administrator uploads three fictional files that look like student data
 * (a roster, a list of teaching assistants, an advising note with a Social Security number shape) into the catalog spec's
 * program. Each is read and then held, with the rule that held it in words and never the matched text. The administrator
 * confirms one clean and withdraws one; the third stays held, and a contributor sees it held without a control and cannot
 * open it. Runs after every other spec: it adds documents to a program they share.
 */

const FILES = { roster: 'privacy-roster.txt', assistants: 'privacy-ta-list.txt', note: 'privacy-advising-note.txt' };

function documentRow(page: Page, filename: string): Locator {
  return page.getByRole('table', { name: 'Documents' }).locator('tr', { has: page.getByRole('button', { name: `Read ${filename}` }) });
}

async function programId(page: Page): Promise<string> {
  const programs = await (await page.request.get('/api/v1/programs')).json() as { id: string; name: string }[];
  return programs.find((p) => p.name === CATALOG_PROGRAM)!.id;
}

test('an administrator decides on documents the screen holds, and others see them held', async ({ page }) => {
  await signInAs(page, ADMIN);
  const id = await programId(page);
  await openSetupStep(page, id, 'Documents');

  const queue = page.getByRole('list', { name: 'Files to upload' });
  await page.locator('p-fileupload input[type="file"]').setInputFiles(Object.values(FILES).map((f) => `e2e/fixtures/${f}`));
  await expect(queue.locator('li')).toHaveCount(3);
  await page.getByLabel(ATTESTATION).check();
  await page.getByRole('button', { name: 'Upload 3 files' }).click();
  for (const file of Object.values(FILES)) {
    await expect(queue.locator(`li[data-file="${file}"]`).getByTestId('upload-state')).toContainText('Ready (1 page)', { timeout: 30_000 });
  }

  // Held, with the rule in words; the administrator has the two decisions, each naming its document.
  const roster = documentRow(page, FILES.roster);
  await expect(roster.getByTestId('privacy-line')).toHaveText('Held for privacy review: a roster or grade heading');
  await expect(documentRow(page, FILES.assistants).getByTestId('privacy-line')).toHaveText('Held for privacy review: many personal names');
  await expect(documentRow(page, FILES.note).getByTestId('privacy-line')).toHaveText('Held for privacy review: a Social Security number shape');
  await expect(roster).toContainText('Held');
  await expectAccessible(page, 'Documents, held for privacy review');

  await documentRow(page, FILES.assistants).getByRole('button', { name: `Confirm that ${FILES.assistants} has no student data` }).click();
  await expect(documentRow(page, FILES.assistants).getByTestId('privacy-line')).toHaveText(
    'Checked by an administrator, no student data (held for: many personal names)');
  await expect(documentRow(page, FILES.assistants).getByRole('button', { name: /^Confirm that|^Withdraw / })).toHaveCount(0);

  await roster.getByRole('button', { name: `Withdraw ${FILES.roster}, it has student data` }).click();
  await expect(roster.getByTestId('privacy-line')).toHaveText('Withdrawn, it holds student data: a roster or grade heading');
  await expect(roster).toContainText('Withdrawn');
  await expectAccessible(page, 'Documents, decided');

  // The page of a held document is the administrator's alone.
  const documents = await (await page.request.get(`/api/v1/programs/${id}/documents`)).json() as { id: string; filename: string }[];
  const note = documents.find((d) => d.filename === FILES.note)!;
  expect((await page.request.get(`/api/v1/documents/${note.id}/pages/1`)).status()).toBe(200);

  await signInAs(page, JORDAN);
  await openSetupStep(page, id, 'Documents');
  const held = documentRow(page, FILES.note);
  await expect(held.getByTestId('privacy-line')).toHaveText('Held for privacy review: a Social Security number shape');
  await expect(held.getByRole('button', { name: /^Confirm that|^Withdraw / })).toHaveCount(0);
  await expect(held.getByRole('button', { name: `Read ${FILES.note}` })).toBeDisabled();
  expect((await page.request.get(`/api/v1/documents/${note.id}/pages/1`)).status()).toBe(404);
  await expectAccessible(page, 'Documents, held, seen by a contributor');
});
