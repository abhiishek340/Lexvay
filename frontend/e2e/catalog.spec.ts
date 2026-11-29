import { Locator, Page } from '@playwright/test';
import {
  ADMIN, ATTESTATION, CATALOG_PROGRAM, JORDAN, PRIYA, SCREENSHOTS, allowConsoleErrors, apiPost, expect, expectAccessible, expectNoSidewaysScroll, openSetupStep, signInAs,
  tabTo, test,
} from './support';

/*
 * Catalog proposals in Program setup (UX-3, on AC-3). An administrator makes a fictional program for Utah, whose rules the
 * seed approves, with one course already recorded at other credits than the catalog states; uploads AC-3's synthetic
 * degree plan (fixtures/catalog-degree-plan.txt, "SYNTHETIC FIXTURE: not the text of any university catalog") and reads
 * it. Each proposal shows its verified quote; accepting a course puts it in Courses, accepting the total takes it off
 * the missing list, the recorded course's other credits answer 409 inline, and a reviewer rejects one with a reason, by
 * keyboard. A contributor sees the same lists without a control. The program stays for academic.spec.ts, whose footer
 * check opens Reject on the proposal left undecided here.
 */

const FILE = 'catalog-degree-plan.txt';

function step(page: Page, name: RegExp): Locator {
  return page.getByRole('list', { name: 'Setup steps' }).getByRole('button', { name });
}

function proposal(page: Page, fact: string): Locator {
  return page.getByTestId('proposal').filter({ has: page.getByTestId('proposal-fact').getByText(fact, { exact: true }) });
}

function manifestEntry(page: Page, kind: string, subject?: string): Locator {
  return page.locator(`[data-testid="manifest-entry"][data-kind="${kind}"]${subject ? `[data-subject="${subject}"]` : ''}`);
}

/**
 * docs/screens/ux-3: light and dark at 1440 and 400 px. The shell's main region scrolls on its own, so the window is made
 * as tall as the step for the picture, then put back.
 */
async function capture(page: Page, name: string): Promise<void> {
  if (!SCREENSHOTS) { return; }
  const size = page.viewportSize();
  for (const width of [1440, 400]) {
    await page.setViewportSize({ width, height: width === 1440 ? 900 : 860 });
    const height = await page.evaluate(() => {
      const main = document.querySelector('main');
      return main ? main.scrollHeight + main.getBoundingClientRect().top : document.documentElement.scrollHeight;
    });
    await page.setViewportSize({ width, height: Math.max(width === 1440 ? 900 : 860, Math.ceil(height)) });
    for (const theme of ['light', 'dark']) {
      await page.evaluate((t) => document.documentElement.setAttribute('data-theme', t), theme);
      await page.mouse.move(0, 0);
      await page.waitForTimeout(600);
      await page.screenshot({ path: `../docs/screens/ux-3/${name}-${width}-${theme}.png` });
    }
  }
  await page.evaluate(() => document.documentElement.setAttribute('data-theme', 'light'));
  if (size) { await page.setViewportSize(size); }
}

test('a reviewer reads a catalog, accepts and rejects what it proposes, and sees what is still missing', async ({ page }) => {
  await signInAs(page, ADMIN);
  const created = await apiPost(page, '/api/v1/programs', {
    name: CATALOG_PROGRAM, licenseType: 'CLINICAL_MENTAL_HEALTH_COUNSELING', catalogYear: '2026-27', jurisdictions: ['UT'],
  });
  expect(created.status()).toBe(201);
  const id = (await created.json()).id as string;
  // Recorded by hand at 4 credits; the catalog says 3, so accepting its row must be refused.
  const course = await apiPost(page, `/api/v1/programs/${id}/courses`, { code: 'COUN 602', title: 'Ethics and Professional Identity', required: true, credits: 4 });
  expect(course.status()).toBe(201);

  // Before a catalog document: one sentence and the way to Documents.
  await openSetupStep(page, id, 'Catalog');
  await expect(step(page, /^5\. Catalog, Not read/)).toBeVisible();
  await expect(page.getByTestId('catalog-documents-empty')).toContainText('No degree plan or handbook yet.');
  await expect(manifestEntry(page, 'PROGRAM_TOTAL_CREDITS')).toContainText('UT-1 Credit hours');
  await expectAccessible(page, 'Catalog, no catalog document');
  await capture(page, 'catalog-empty');

  // The synthetic degree plan, uploaded as a program document of kind Degree plan.
  await page.getByTestId('catalog-documents-empty').getByRole('button', { name: 'Open Documents' }).click();
  await expect(page.getByRole('heading', { level: 2, name: 'Documents', exact: true })).toBeVisible();
  await page.locator('p-fileupload input[type="file"]').setInputFiles(`e2e/fixtures/${FILE}`);
  const queue = page.getByRole('list', { name: 'Files to upload' });
  await queue.getByRole('combobox', { name: `Kind of ${FILE}` }).click();
  await page.getByRole('option', { name: 'Degree plan' }).click();
  await page.getByLabel(ATTESTATION).check();
  await page.getByRole('button', { name: 'Upload 1 file' }).click();
  await expect(queue.locator(`li[data-file="${FILE}"]`).getByTestId('upload-state')).toContainText('Ready (1 page)', { timeout: 30_000 });

  // Read catalog: one poller follows the job; the row then says what the reading stored, from the job's own result (JOB-1).
  const auditRequests: string[] = [];
  const jobResults: { proposed: number; dropped: number }[] = [];
  page.on('request', (r) => { if (new URL(r.url()).pathname === '/api/v1/audit') { auditRequests.push(r.url()); } });
  page.on('response', async (r) => {
    if (!/^\/api\/v1\/jobs\/[^/]+$/.test(new URL(r.url()).pathname)) { return; }
    const body = await r.json().catch(() => null);
    if (body?.result?.type === 'PROPOSE_ACADEMIC_FACTS') { jobResults.push(body.result); }
  });
  await step(page, /^5\. Catalog/).click();
  const row = page.locator(`li[data-document="${FILE}"]`);
  await expect(row).toContainText('Degree plan · 1 page');
  await row.getByRole('button', { name: `Read catalog: ${FILE}` }).click();
  await expect(row.getByTestId('reading-result')).toHaveText(/^\d+ facts proposed$/, { timeout: 30_000 });
  await expect.poll(() => jobResults.length).toBe(1);
  await expect(row.getByTestId('reading-result')).toHaveText(`${jobResults[0].proposed} facts proposed`);
  expect(jobResults[0].dropped).toBe(0);
  expect(auditRequests, 'the step reads the job result, not the audit log').toEqual([]);
  await expect(page.getByTestId('message')).toContainText('Catalog read.');
  await expect(step(page, /^5\. Catalog, \d+ to decide/)).toBeVisible();

  // Each fact in words, as the page states it, with its verified quote; a range stays a range.
  const foundations = proposal(page, 'COUN 601 · Foundations of Practice · 3 credits');
  await expect(foundations.getByTestId('proposal-quote')).toHaveText('COUN 601 | Foundations of Practice | 3');
  await expect(foundations).toContainText(FILE);
  await expect(foundations.getByTestId('proposal-state')).toHaveText('Proposed');
  await expect(proposal(page, 'COUN 610 · Clinical Skills Laboratory · Credits: 3–4, not recorded until a person sets them')).toBeVisible();
  await expect(proposal(page, '60 credits in total').getByTestId('proposal-quote')).toHaveText('Total credits: 60');
  await expect(proposal(page, 'Choose 6 credits of COUN 645, COUN 650, COUN 655')).toContainText('COUN 645 · Group Methods · 3 credits');
  // No bulk accept: every Accept names its one fact.
  await expect(page.getByRole('button', { name: /^Accept all|^Accept every/ })).toHaveCount(0);
  await expectAccessible(page, 'Catalog, proposals');

  // Accepting a course records it, and Courses lists it; a required course without a syllabus now lacks its description.
  await expect(manifestEntry(page, 'COURSE_DESCRIPTION', 'COUN 601')).toHaveCount(0);
  await foundations.getByRole('button', { name: 'Accept: COUN 601 · Foundations of Practice · 3 credits' }).click();
  await expect(foundations.getByTestId('proposal-state')).toHaveText(/^Accepted by Northfield Admin on \d{1,2}\s\w{3}\s\d{4}$/);
  await expect(foundations.getByRole('button')).toHaveCount(0);
  await expect(manifestEntry(page, 'COURSE_DESCRIPTION', 'COUN 601')).toBeVisible();

  // Accepting the total takes it off the missing list.
  await proposal(page, '60 credits in total').getByRole('button', { name: 'Accept: 60 credits in total' }).click();
  await expect(proposal(page, '60 credits in total').getByTestId('proposal-state')).toHaveText(/^Accepted by /);
  await expect(manifestEntry(page, 'PROGRAM_TOTAL_CREDITS')).toHaveCount(0);

  // The course recorded at other credits: the server's sentence under the row, and nothing changes.
  allowConsoleErrors(page, /status of 409.*\/api\/v1\/proposals\/[^/]+\/decision/);
  const ethics = proposal(page, 'COUN 602 · Ethics and Professional Identity · 3 credits');
  await ethics.getByRole('button', { name: /^Accept: / }).click();
  await expect(ethics.getByTestId('proposal-error')).toHaveText('COUN 602 is already in the program with 4 credits; this page says 3. Nothing was changed. '
    + 'A person can add a new version of the course.');
  await expect(ethics.getByTestId('proposal-state')).toHaveText('Proposed');
  await expectAccessible(page, 'Catalog, a refused acceptance');
  await capture(page, 'catalog-proposals');

  await step(page, /^3\. Courses/).click();
  await expect(page.getByRole('table', { name: 'Courses' }).getByRole('row').filter({ hasText: 'COUN 601' })).toBeVisible();

  // A reviewer rejects with a reason, by keyboard only: Reject, the reason, then the dialog's Reject.
  await signInAs(page, PRIYA);
  await openSetupStep(page, id, 'Catalog');
  await expect(ethics.getByTestId('proposal-state')).toHaveText('Proposed');
  const reject = ethics.getByRole('button', { name: /^Reject: / });
  await tabTo(page, reject, 120);
  await page.keyboard.press('Enter');
  const dialog = page.getByRole('dialog', { name: 'Reject proposed fact' });
  await expect(dialog.getByTestId('reject-fact')).toHaveText('COUN 602 · Ethics and Professional Identity · 3 credits');
  await expect(dialog.getByLabel('Reason')).toBeFocused();
  const confirm = dialog.getByRole('button', { name: 'Reject', exact: true });
  await tabTo(page, confirm, 5);
  await page.keyboard.press('Enter');
  await expect(dialog.getByText('Enter a reason.')).toBeVisible();
  await expect(dialog.getByLabel('Reason')).toBeFocused();
  await page.keyboard.type('Recorded by hand at 4 credits; the catalog row is out of date');
  await expectAccessible(page, 'Reject proposed fact');
  await capture(page, 'catalog-reject');
  await tabTo(page, confirm, 5);
  await page.keyboard.press('Enter');
  await expect(dialog).toBeHidden();
  await expect(ethics.getByTestId('proposal-state'))
    .toHaveText(/^Rejected by Dr\. Priya Raman on \d{1,2}\s\w{3}\s\d{4}: Recorded by hand at 4 credits; the catalog row is out of date$/);
  await expect(ethics.getByTestId('proposal-state')).toBeFocused();

  // A reviewer accepts by keyboard too; the focus lands on the words that now say where the fact stands.
  const lab = proposal(page, 'COUN 610 · Clinical Skills Laboratory · Credits: 3–4, not recorded until a person sets them');
  await tabTo(page, lab.getByRole('button', { name: /^Accept: / }), 120);
  await page.keyboard.press('Enter');
  await expect(lab.getByTestId('proposal-state')).toHaveText(/^Accepted by Dr\. Priya Raman on /);
  await expect(lab.getByTestId('proposal-state')).toBeFocused();
  // A range is never narrowed: the course is recorded with its credits not set, and the missing list says so.
  await expect(manifestEntry(page, 'COURSE_CREDITS', 'COUN 610')).toContainText('The credits of COUN 610 are not recorded.');

  // At 400 px and in the dark theme: no sideways scroll, nothing serious for axe.
  await page.setViewportSize({ width: 400, height: 860 });
  await expectNoSidewaysScroll(page);
  await page.evaluate(() => document.documentElement.setAttribute('data-theme', 'dark'));
  await expectAccessible(page, 'Catalog at 400 px');
  await page.evaluate(() => document.documentElement.setAttribute('data-theme', 'light'));

  // A contributor reads the same lists and quotes, with no control.
  await page.setViewportSize({ width: 1280, height: 900 });
  await signInAs(page, JORDAN);
  await openSetupStep(page, id, 'Catalog');
  await expect(foundations.getByTestId('proposal-quote')).toBeVisible();
  await expect(page.getByRole('main').getByRole('button', { name: /^(Read catalog|Accept|Reject)/ })).toHaveCount(0);
  await expect(page.getByTestId('manifest')).toBeVisible();
  await expectAccessible(page, 'Catalog, read only');
  await capture(page, 'catalog-read-only');
});
