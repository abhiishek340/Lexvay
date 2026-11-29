import { copyFileSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { Locator, Page } from '@playwright/test';
import { ADMIN, PASSWORD, PRIYA, SCREENSHOTS, expect, expectAccessible, nav, test } from './support';

/*
 * Academic sources and exported programs (UX-2). An administrator registers a drop folder under the e2e stack's drop
 * root (scripts/e2e.sh), and the test leaves the fictional sample export of docs/samples/academic-export there, written
 * with the new source's id as AC-2 requires; a second export withdraws a course, a third the program. The tests share
 * the database and run in order, after every other spec: the export adds a program to the tenant.
 */

const DROP_ROOT = process.env['LEXVAY_ACADEMIC_DROP_ROOT'] ?? '';
const SAMPLE = '../docs/samples/academic-export';
const FOLDER = 'northfield-registrar';
const LABEL = 'Registrar export (fictional)';
const PROGRAM = 'Fictional M.S. in Clinical Mental Health Counseling';
const FIRST = 'fictional-2026-11-28T0200';
const SECOND = 'fictional-2026-11-29T0200';
const THIRD = 'fictional-2026-11-30T0200';

/** Writes an export of the sample into the source's folder: the sample itself, or a delta that withdraws the given ids. */
function leaveExport(sourceId: string, exportId: string, generatedAt: string, deletedIds: string[] = []): void {
  const sample = JSON.parse(readFileSync(join(SAMPLE, 'manifest.json'), 'utf8'));
  const manifest = deletedIds.length === 0
    ? { ...sample, sourceId, exportId, generatedAt }
    : { ...sample, sourceId, exportId, generatedAt, mode: 'DELTA', programs: [], courses: [], pathwayGroups: [], documents: [], deletedIds };
  const folder = join(DROP_ROOT, FOLDER);
  mkdirSync(join(folder, 'docs'), { recursive: true });
  copyFileSync(join(SAMPLE, 'docs', 'coun600-syllabus.txt'), join(folder, 'docs', 'coun600-syllabus.txt'));
  writeFileSync(join(folder, 'manifest.json'), JSON.stringify(manifest, null, 2));
}

/**
 * Signs in afresh. After the setup spec the home screen lists programs instead of opening one, so the shared signIn
 * (which expects the rail at once) does not fit; every screen here is opened by its address.
 */
async function signInAs(page: Page, email: string): Promise<void> {
  await page.context().clearCookies();
  await page.goto('/login');
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password').fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page).not.toHaveURL(/\/login$/);
}

async function sourceId(page: Page): Promise<string> {
  const sources = await (await page.request.get('/api/v1/academic-sources')).json() as { id: string; label: string }[];
  return sources.find((s) => s.label === LABEL)!.id;
}

async function programId(page: Page): Promise<string> {
  const programs = await (await page.request.get('/api/v1/programs')).json() as { id: string; name: string }[];
  return programs.find((p) => p.name === PROGRAM)!.id;
}

function row(page: Page): Locator {
  return page.getByRole('row').filter({ has: page.getByRole('button', { name: LABEL }) });
}

function detail(page: Page): Locator {
  return page.getByRole('region', { name: `${LABEL}, details` });
}

async function openSources(page: Page): Promise<void> {
  await page.goto('/academic-sources');
  await expect(page.getByRole('heading', { level: 1, name: 'Academic sources' })).toBeVisible();
  await expect(nav(page, 'Academic sources')).toHaveAttribute('aria-current', 'page');
}

async function openRow(page: Page): Promise<void> {
  const disclosure = page.getByRole('button', { name: LABEL });
  if ((await disclosure.getAttribute('aria-expanded')) !== 'true') { await disclosure.click(); }
  await expect(detail(page)).toBeVisible();
}

/** Sync now, then the newest sync in the history once the screen's poller has seen it. */
async function syncNow(page: Page, exportId: string): Promise<Locator> {
  await openRow(page);
  await detail(page).getByRole('button', { name: 'Sync now' }).click();
  await expect(page.getByTestId('message')).toHaveText(`${LABEL} synced, export ${exportId}.`, { timeout: 60_000 });
  const newest = detail(page).getByTestId('sync-history').getByRole('listitem').first();
  await expect(newest).toContainText(exportId);
  return newest;
}

async function openSetupStep(page: Page, id: string, step: string): Promise<void> {
  await page.goto(`/programs/${id}/setup`);
  await expect(page.getByRole('heading', { level: 1, name: 'Program setup' })).toBeVisible();
  // Setup opens the first step with work left once the program has loaded; choose the step after that, or it is moved.
  await expect(page.getByRole('button', { name: /^3\. Courses, (?!None yet)/ })).toBeVisible();
  await page.getByRole('button', { name: new RegExp(`^\\d\\. ${step},`) }).click();
  await expect(page.getByRole('heading', { level: 2, name: step, exact: true })).toBeVisible();
}

/** Presses Tab until `target` has the focus, as a keyboard user would reach it. */
async function tabTo(page: Page, target: Locator, max = 60): Promise<void> {
  for (let i = 0; i < max; i++) {
    if (await target.evaluate((el) => el === document.activeElement)) { return; }
    await page.keyboard.press('Tab');
  }
  throw new Error('the keyboard never reached the element');
}

async function expectNoSidewaysScroll(page: Page): Promise<void> {
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  expect(overflow, 'horizontal page scroll').toBeLessThanOrEqual(0);
}

/**
 * UX-2 screenshots, light and dark at 1440 and 400 px, into docs/screens/ux-2; then back to the size the test runs at.
 * The shell's main region scrolls on its own, so `target` is scrolled into view first.
 */
async function capture(page: Page, name: string, target?: Locator): Promise<void> {
  if (!SCREENSHOTS) { return; }
  const size = page.viewportSize();
  for (const width of [1440, 400]) {
    await page.setViewportSize({ width, height: width === 1440 ? 900 : 860 });
    if (target) { await target.evaluate((el) => el.scrollIntoView({ block: 'start' })); }
    for (const theme of ['light', 'dark']) {
      await page.evaluate((t) => document.documentElement.setAttribute('data-theme', t), theme);
      await page.mouse.move(0, 0);
      await page.waitForTimeout(600);
      await page.screenshot({ path: `../docs/screens/ux-2/${name}-${width}-${theme}.png`, fullPage: true });
    }
  }
  await page.evaluate(() => document.documentElement.setAttribute('data-theme', 'light'));
  if (size) { await page.setViewportSize(size); }
}

test('an administrator adds a drop folder for the fictional sample export, syncs it and sees what it created', async ({ page }) => {
  expect(DROP_ROOT, 'LEXVAY_ACADEMIC_DROP_ROOT (scripts/e2e.sh)').not.toBe('');
  await signInAs(page, ADMIN);
  await openSources(page);
  await expect(page.getByText('No academic sources yet.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Add source' }), 'the empty state holds the one Add source').toHaveCount(1);
  await expectAccessible(page, 'Academic sources, none yet');
  await capture(page, 'empty');

  // The dialog checks its fields by the server's rules; SFTP takes a pinned fingerprint and the name of a key variable, never a key.
  await page.getByRole('button', { name: 'Add source' }).first().click();
  const add = page.getByRole('dialog', { name: 'Add source' });
  await add.getByRole('button', { name: 'Add source' }).click();
  await expect(add.getByText('Enter a label.')).toBeVisible();
  await expect(add.getByLabel('Label', { exact: true })).toBeFocused();
  await add.getByLabel('Label', { exact: true }).fill(LABEL);
  await add.getByRole('button', { name: 'SFTP' }).click();
  await expect(add.getByText('Compare with ssh-keygen -l')).toBeVisible();
  await expect(add.getByLabel(/private key|password|secret/i)).toHaveCount(0);
  await add.getByLabel('Host key fingerprint').fill('16:27:ac:a5:76:28:2d:36:63:1b:56:4d:eb:df:a6:48');
  await add.getByRole('button', { name: 'Add source' }).click();
  await expect(add.getByText(/This is an MD5 fingerprint/)).toBeVisible();
  await expectAccessible(page, 'Add academic source, SFTP');
  await capture(page, 'add-sftp', add);
  await add.getByRole('button', { name: 'Drop folder' }).click();
  await add.getByLabel('Folder', { exact: true }).fill(FOLDER);
  await expectAccessible(page, 'Add academic source, drop folder');
  await capture(page, 'add-drop-folder', add);
  await add.getByRole('button', { name: 'Add source' }).click();
  await expect(add).toBeHidden();
  await expect(page.getByRole('button', { name: LABEL })).toBeFocused();

  await expect(row(page).getByTestId('academic-health')).toHaveText('Not synced yet');
  await expect(row(page)).toContainText('Drop folder');
  await expect(row(page)).toContainText('Daily');
  await expect(row(page).getByTestId('academic-last-attempt')).toHaveText('Never');

  leaveExport(await sourceId(page), FIRST, '2026-11-28T02:00:00Z');
  await openRow(page);
  await expect(detail(page)).toContainText('Not synced yet.');
  await expect(detail(page).getByRole('definition').first()).toHaveText(FOLDER);
  const newest = await syncNow(page, FIRST);
  await expect(newest.getByTestId('sync-counts')).toHaveText('1 program, 3 courses, 2 groups and 1 document created · 0 unchanged · 0 withdrawn');
  await expect(newest).toContainText('Full · Checkpoint');
  await expect(row(page).getByTestId('academic-health')).toHaveText('Current');
  await expect(row(page).getByTestId('academic-last-attempt')).toHaveText('Just now');
  await expectAccessible(page, 'Academic source with its history');
  await capture(page, 'sources');
});

test('the history is read again when the row opens, newest first, with the checkpoint', async ({ page }) => {
  await signInAs(page, ADMIN);
  await openSources(page);
  await expect(page.getByRole('button', { name: LABEL })).toHaveAttribute('aria-expanded', 'false');
  await openRow(page);
  const syncs = detail(page).getByTestId('sync-history').getByRole('listitem');
  await expect(syncs).toHaveCount(1);
  await expect(syncs.first().locator('.lx-mono')).toHaveText(FIRST);
  await expect(detail(page)).toContainText('Every program in the export');
  await expect(detail(page).getByRole('definition').filter({ hasText: FIRST })).toContainText(/Generated 2026-11-2[78] \d\d:\d\d/);
  await page.getByRole('button', { name: LABEL }).click();
  await expect(detail(page)).toHaveCount(0);
});

test('the exported program has no target state until an administrator adds one, and the audit trail records it', async ({ page }) => {
  await signInAs(page, ADMIN);
  const id = await programId(page);
  await openSetupStep(page, id, 'Readiness');
  const targets = page.getByTestId('target-states');
  await expect(targets).toContainText('None yet.');
  await expect(page.locator('[data-check="RULES"]')).toContainText('No target states yet');
  await expect(page.locator('[data-check="RULES"]')).toContainText('Blocks the run');
  await expect(page.getByText(/A state cannot be removed/)).toBeVisible();

  await targets.getByRole('combobox', { name: 'Add a target state' }).click();
  await page.getByRole('searchbox').fill('Colorado');
  await page.getByRole('option', { name: 'Colorado' }).click();
  await targets.getByRole('button', { name: 'Add state' }).click();
  await expect(targets.getByRole('listitem')).toHaveText(['ColoradoCO']);
  await expect(page.getByTestId('message')).toHaveText('Target state added. Colorado is a target state of this program.');
  await expect(page.locator('[data-check="RULES"]')).not.toContainText('No target states yet');
  await expectAccessible(page, 'Program setup, readiness with target states');
  await capture(page, 'setup-readiness', targets);

  await nav(page, 'Audit trail').click();
  await expect(page.getByText('Northfield Admin added Colorado as a target state of a program').first()).toBeVisible();
});

test('a second export withdraws a course: it stays in setup, says so, and leaves the counts', async ({ page }) => {
  await signInAs(page, ADMIN);
  leaveExport(await sourceId(page), SECOND, '2026-11-29T02:00:00Z', ['C-650']);
  await openSources(page);
  const newest = await syncNow(page, SECOND);
  await expect(newest.getByTestId('sync-counts')).toHaveText('Nothing created · 0 unchanged · 1 withdrawn');
  await expect(newest).toContainText('Delta · Checkpoint');
  await expect(detail(page).getByTestId('sync-history').getByRole('listitem')).toHaveCount(2);

  await openSetupStep(page, await programId(page), 'Courses');
  const courses = page.getByRole('table', { name: 'Courses' });
  const course = courses.getByRole('row').filter({ hasText: 'COUN 650' });
  await expect(course.getByTestId('withdrawn')).toHaveText(new RegExp(`^Withdrawn by export ${SECOND} on \\d{1,2} [A-Z][a-z]{2} \\d{4}$`));
  await expect(courses.getByRole('row').filter({ hasText: 'COUN 600' }).getByTestId('withdrawn')).toHaveCount(0);
  await expect(page.getByRole('button', { name: /^3\. Courses, 2 courses/ })).toBeVisible();

  // Where the program came from: one quiet line under the title, not repeated on every course the same export created.
  await expect(page.locator('.lx-page-header').getByTestId('origin')).toHaveText(`From ${LABEL}, export ${FIRST}`);
  await expect(courses.getByTestId('origin')).toHaveCount(0);
  await expectAccessible(page, 'Program setup, a withdrawn course');
  await capture(page, 'setup-withdrawn-course', course);

  // The graduation paths mark the withdrawn course beside its code, and only that one.
  const paths = page.getByTestId('pathway').getByRole('table', { name: 'Graduation paths' });
  const withdrawn = paths.locator('[data-code="COUN 650"]').getByTestId('withdrawn');
  await expect(withdrawn).toHaveText('withdrawn');
  await expect(withdrawn).toHaveAttribute('title', new RegExp(`^Withdrawn by export ${SECOND} on \\d{1,2} [A-Z][a-z]{2} \\d{4}$`));
  await expect(paths.locator('[data-code="COUN 660"]').getByTestId('withdrawn')).toHaveCount(0);
  await expect(paths.locator('[data-code="COUN 600"]').getByTestId('withdrawn')).toHaveCount(0);
  await expectAccessible(page, 'Program setup, graduation paths with a withdrawn course');
  await capture(page, 'setup-paths-withdrawn', page.getByTestId('pathway'));
});

test('a reviewer reads the sources and their history and is offered nothing that changes them', async ({ page }) => {
  await signInAs(page, PRIYA);
  await openSources(page);
  await expect(page.getByRole('button', { name: 'Add source' })).toHaveCount(0);
  await openRow(page);
  await expect(detail(page).getByTestId('sync-history').getByRole('listitem')).toHaveCount(2);
  for (const name of ['Sync now', 'Pause', 'Resume']) { await expect(detail(page).getByRole('button', { name })).toHaveCount(0); }
  await expectAccessible(page, 'Academic sources, reviewer');

  await openSetupStep(page, await programId(page), 'Readiness');
  await expect(page.getByTestId('target-states').getByRole('listitem')).toHaveText(['ColoradoCO']);
  await expect(page.getByRole('combobox', { name: 'Add a target state' })).toHaveCount(0);
});

test('an administrator works the screen from the keyboard alone', async ({ page }) => {
  await signInAs(page, ADMIN);
  await openSources(page);
  const disclosure = page.getByRole('button', { name: LABEL });
  await tabTo(page, disclosure);
  await page.keyboard.press('Enter');
  await expect(disclosure).toHaveAttribute('aria-expanded', 'true');

  // Pause and Resume answer at once; the schedule column follows.
  await tabTo(page, detail(page).getByRole('button', { name: 'Pause' }));
  await page.keyboard.press('Enter');
  await expect(row(page)).toContainText('Paused');
  await expect(page.getByTestId('message')).toHaveText(`${LABEL} paused.`);
  await expect(detail(page).getByRole('button', { name: 'Resume' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(row(page)).toContainText('Daily');
  await expect(page.getByTestId('message')).toHaveText(`${LABEL} resumed.`);

  // Sync now of the export already applied: recorded as an attempt, nothing new in the history.
  await page.keyboard.press('Shift+Tab');
  await expect(detail(page).getByRole('button', { name: 'Sync now' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByTestId('message')).toHaveText(`${LABEL} synced, export ${SECOND}.`, { timeout: 60_000 });
  await expect(detail(page).getByTestId('sync-history').getByRole('listitem')).toHaveCount(2);

  // The dialog opens and closes from the keyboard, and gives the focus back to its button.
  const add = page.getByRole('button', { name: 'Add source' }).first();
  await tabTo(page, add);
  await page.keyboard.press('Enter');
  const dialog = page.getByRole('dialog', { name: 'Add source' });
  await expect(dialog).toBeVisible();
  await expect(dialog.getByLabel('Label', { exact: true })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(add).toBeFocused();
});

test('at 400 px and in the dark theme the screen fits and stays accessible', async ({ page }) => {
  await page.setViewportSize({ width: 400, height: 860 });
  await signInAs(page, ADMIN);
  await page.goto('/academic-sources');
  await expect(page.getByRole('heading', { level: 1, name: 'Academic sources' })).toBeVisible();
  await openRow(page);
  await expectNoSidewaysScroll(page);
  await page.evaluate(() => document.documentElement.setAttribute('data-theme', 'dark'));
  await expect(row(page).getByTestId('academic-health')).toHaveText('Current');
  await expectAccessible(page, 'Academic sources at 400 px');
  await page.evaluate(() => document.documentElement.setAttribute('data-theme', 'light'));
});

test('a third export withdraws the program: setup and the overview say so and offer no run', async ({ page }) => {
  await signInAs(page, ADMIN);
  leaveExport(await sourceId(page), THIRD, '2026-11-30T02:00:00Z', ['P-CMHC']);
  await openSources(page);
  const newest = await syncNow(page, THIRD);
  await expect(newest.getByTestId('sync-counts')).toHaveText('Nothing created · 0 unchanged · 1 withdrawn');

  const id = await programId(page);
  await page.goto(`/programs/${id}/overview`);
  const notice = page.getByTestId('program-withdrawn');
  await expect(notice).toContainText(`Withdrawn by export ${THIRD} on`);
  await expect(notice).toContainText('Run assessment is not offered');
  await expect(page.getByRole('button', { name: 'Run assessment' })).toHaveCount(0);
  await expectAccessible(page, 'Overview of a withdrawn program');
  await capture(page, 'overview-withdrawn');

  await openSetupStep(page, id, 'Readiness');
  await expect(page.getByTestId('program-withdrawn')).toBeVisible();
  await expect(page.getByTestId('run-not-offered')).toHaveText('Run assessment is not offered: an export withdrew this program.');
  await expect(page.getByRole('button', { name: 'Run assessment' })).toHaveCount(0);
  await expectAccessible(page, 'Program setup of a withdrawn program');
  await capture(page, 'setup-withdrawn-program');

  // Nothing is removed: a reviewer still finds the program and its courses.
  await signInAs(page, PRIYA);
  await openSetupStep(page, id, 'Courses');
  await expect(page.getByRole('table', { name: 'Courses' }).getByRole('row').filter({ hasText: 'COUN 600' })).toBeVisible();
});

/** The open dialog's footer starts where its body ends: the buttons never lie over a field, however short the window. */
async function expectFooterClear(page: Page, dialog: Locator, name: string): Promise<void> {
  await expect(dialog).toBeVisible();
  await expect.poll(() => dialog.evaluate((el) => el.getAnimations().filter((a) => a.playState === 'running').length)).toBe(0);
  // Measured once the dialog has stopped scaling in (its enter motion).
  await expect.poll(async () => {
    const body = (await dialog.locator('.p-dialog-content').boundingBox())!;
    const footer = (await dialog.locator('.p-dialog-footer').boundingBox())!;
    return footer.y - (body.y + body.height);
  }, { message: `${name}: the footer starts below the body` }).toBeGreaterThanOrEqual(-0.5);
  if (!SCREENSHOTS) { return; }
  for (const theme of ['light', 'dark']) {
    await page.evaluate((t) => document.documentElement.setAttribute('data-theme', t), theme);
    await page.mouse.move(0, 0);
    await page.waitForTimeout(600);
    await expect(dialog).toBeVisible();
    await page.screenshot({ path: `../docs/screens/ux-2/dialog-${name}-400-${theme}.png` });
  }
  await page.evaluate(() => document.documentElement.setAttribute('data-theme', 'light'));
}

test('every form dialog keeps its footer under its body at 400 px', async ({ page }) => {
  await page.setViewportSize({ width: 400, height: 860 });
  await signInAs(page, ADMIN);
  const programs = await (await page.request.get('/api/v1/programs')).json() as { id: string; name: string }[];
  const seeded = programs.find((p) => p.name === 'M.S. Clinical Mental Health Counseling')!.id;

  // Academic sources, SFTP, with every field's message showing: the tallest form.
  await page.goto('/academic-sources');
  await page.getByRole('button', { name: 'Add source' }).first().click();
  const academic = page.getByRole('dialog', { name: 'Add source' });
  await academic.getByRole('button', { name: 'SFTP' }).click();
  await academic.getByRole('button', { name: 'Add source' }).click();
  await expectFooterClear(page, academic, 'add-academic-sftp');
  await page.keyboard.press('Escape');

  // Rule sources (UX-1): Add source with its messages, then Edit governance.
  await page.goto(`/programs/${seeded}/rules/sources`);
  await page.getByRole('button', { name: 'Add source' }).first().click();
  const rule = page.getByRole('dialog', { name: 'Add source' });
  await rule.getByRole('button', { name: 'Add source' }).click();
  await expectFooterClear(page, rule, 'add-rule-source');
  await page.keyboard.press('Escape');
  await page.getByRole('button', { name: 'Demo rule source - Colorado (fictional)' }).click();
  await page.getByRole('button', { name: 'Edit governance' }).click();
  await expectFooterClear(page, page.getByRole('dialog', { name: /^Governance of / }), 'governance');
  await page.keyboard.press('Escape');

  // Rules: New rule version, and Record status on a version.
  const versions = await (await page.request.get('/api/v1/rule-versions')).json() as { id: string }[];
  // On a version's own address, so the list's first selection does not move the screen under the open dialog.
  await page.goto(`/programs/${seeded}/rules/${versions[0].id}`);
  await expect(page.getByRole('heading', { level: 2 }).first()).toBeVisible();
  await page.getByRole('button', { name: 'New rule version' }).click();
  await expectFooterClear(page, page.getByRole('dialog', { name: 'New rule version' }), 'new-rule-version');
  await page.keyboard.press('Escape');
  await signInAs(page, PRIYA); // A reviewer records a legal status.
  await page.goto(`/programs/${seeded}/rules/${versions[0].id}`);
  await page.getByRole('button', { name: 'Record status' }).click();
  await expectFooterClear(page, page.getByRole('dialog', { name: 'Record status' }), 'record-status');
  await page.keyboard.press('Escape');

  // Program setup: Add course and New catalog year.
  await signInAs(page, ADMIN);
  await openSetupStep(page, seeded, 'Courses');
  await page.getByRole('button', { name: 'Add course' }).click();
  await expectFooterClear(page, page.getByRole('dialog', { name: 'Add course' }), 'add-course');
  await page.keyboard.press('Escape');
  await page.getByRole('button', { name: /^New catalog year for / }).first().click();
  await expectFooterClear(page, page.getByRole('dialog', { name: 'New catalog year' }), 'new-catalog-year');
  await page.keyboard.press('Escape');
});
