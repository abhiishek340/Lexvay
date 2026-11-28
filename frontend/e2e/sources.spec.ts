import { Locator, Page } from '@playwright/test';
import {
  ADMIN, JORDAN, PRIYA, SCREENSHOTS, allowConsoleErrors, apiPost, expect, expectAccessible, goTo, programIdFromUrl, signIn, switchUser, test,
} from './support';

/*
 * Rules · Sources and the legal status of a rule version (UX-1) against the seeded Northfield data. The seed registers
 * one source, for Colorado, at an address that does not resolve (example.invalid), with its access not reviewed; the
 * e2e stack sets a fictional monitoring contact, so a check runs and ends at "Could not fetch" without any request
 * leaving the machine. The tests share the database and run in order: the overview reads the source as stale before
 * an administrator permits, checks and pauses it.
 */

const SOURCE = 'Demo rule source - Colorado (fictional)';
const IDAHO_LABEL = 'Demo rule set - Idaho (fictional) 2027';

function sourceRow(page: Page) {
  return page.getByRole('row').filter({ has: page.getByRole('button', { name: SOURCE }) });
}

function detail(page: Page) {
  return page.getByRole('region', { name: `${SOURCE}, details` });
}

async function openSources(page: Page): Promise<void> {
  await goTo(page, 'Rules');
  await page.getByRole('navigation', { name: 'Rules views' }).getByRole('link', { name: 'Sources' }).click();
  await expect(page).toHaveURL(/\/rules\/sources/);
  await expect(page.getByRole('heading', { level: 1, name: 'Rules' })).toBeVisible();
  await expect(page.getByRole('navigation', { name: 'Rules views' }).getByRole('link', { name: 'Sources' })).toHaveAttribute('aria-current', 'page');
  await expect(sourceRow(page)).toBeVisible();
}

/**
 * UX-1 screenshots, light and dark at 1440 and 400 px, into docs/progress/ux-1; then back to the size the test runs at.
 * The shell's main region scrolls on its own, so a full-page shot ends at the window: `target` is scrolled into view
 * first at 400 px, where the version detail sits below the version list.
 */
async function capture(page: Page, name: string, target?: Locator): Promise<void> {
  if (!SCREENSHOTS) { return; }
  const size = page.viewportSize();
  for (const width of [1440, 400]) {
    await page.setViewportSize({ width, height: width === 1440 ? 900 : 860 });
    if (target && width === 400) { await target.evaluate((el) => el.scrollIntoView({ block: 'start' })); }
    for (const theme of ['light', 'dark']) {
      await page.evaluate((t) => document.documentElement.setAttribute('data-theme', t), theme);
      await page.mouse.move(0, 0);
      await page.waitForTimeout(600);
      await page.screenshot({ path: `../docs/progress/ux-1/${name}-${width}-${theme}.png`, fullPage: true });
    }
  }
  await page.evaluate(() => document.documentElement.setAttribute('data-theme', 'light'));
  if (size) { await page.setViewportSize(size); }
}

async function expectNoSidewaysScroll(page: Page): Promise<void> {
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  expect(overflow, 'horizontal page scroll').toBeLessThanOrEqual(0);
}

test('the overview says Colorado has an upcoming rule and a stale source, and the notice opens its sources', async ({ page }) => {
  await signIn(page, PRIYA);
  const colorado = page.getByTestId('state-row-CO');
  const notices = colorado.getByTestId('rule-notice');
  await expect(notices).toHaveText(['Upcoming from 2027-01-01', 'Source stale']);
  await expect(colorado.locator('.lx-rules-label')).toHaveText('Demo rule set - Colorado (fictional) 2026');
  await expectAccessible(page, 'Program overview with rule notices');
  await capture(page, 'overview-notices', colorado);

  await colorado.getByRole('link', { name: 'Source stale, Colorado' }).click();
  await expect(page).toHaveURL(/\/rules\/sources\?state=CO$/);
  await expect(page.getByRole('tab', { name: 'Colorado', exact: true })).toHaveAttribute('aria-selected', 'true');
  await expect(sourceRow(page).getByTestId('source-health')).toHaveText('Not reviewed');
  await expect(sourceRow(page)).toContainText('example.invalid');
  await expect(sourceRow(page)).toContainText('Other');
  await expect(sourceRow(page)).toContainText('Not checked yet');
  await expect(sourceRow(page)).toContainText('Not scheduled');
  await expectAccessible(page, 'Rule sources');
  await capture(page, 'sources');

  // A state without sources says so in one line, with the action to add one.
  await page.getByRole('tab', { name: 'Utah', exact: true }).click();
  await expect(page).toHaveURL(/\?state=UT$/);
  await expect(page.getByText('No sources for Utah yet.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Add source' })).toHaveCount(2);
  await capture(page, 'sources-empty-state');
});

test('a contributor reads a source and its governance and is offered nothing that changes it', async ({ page }) => {
  await signIn(page, JORDAN);
  await openSources(page);
  await expect(page.getByRole('button', { name: 'Add source' })).toHaveCount(0);
  await page.getByRole('button', { name: SOURCE }).click();
  await expect(page.getByRole('button', { name: SOURCE })).toHaveAttribute('aria-expanded', 'true');
  const governance = detail(page).getByRole('definition');
  await expect(governance.first()).toHaveText('example.invalid');
  await expect(detail(page)).toContainText('Not checked yet.');
  for (const name of ['Check now', 'Pause', 'Resume', 'Edit governance']) {
    await expect(detail(page).getByRole('button', { name })).toHaveCount(0);
  }
  await expectAccessible(page, 'Rule source detail, contributor');
});

test('an administrator is refused an address that does not resolve, then permits, checks and pauses the seeded source', async ({ page }) => {
  await signIn(page, ADMIN);
  await openSources(page);

  // Add source: the server accepts only an address that resolves to a public host, and says why beside the address.
  allowConsoleErrors(page, /status of 400.*\/api\/v1\/rule-sources\)/);
  await page.getByRole('button', { name: 'Add source' }).first().click();
  const add = page.getByRole('dialog', { name: 'Add source' });
  await add.getByRole('button', { name: 'Add source' }).click();
  await expect(add.getByText('Choose a state.')).toBeVisible();
  await add.getByRole('combobox', { name: 'State' }).click();
  await page.getByRole('searchbox').fill('Colorado');
  await page.getByRole('option', { name: 'Colorado (CO)' }).click();
  await expect(add.getByLabel('License type')).toHaveValue('CLINICAL_MENTAL_HEALTH_COUNSELING');
  await add.getByLabel('Label').fill('Demo board bulletin - Colorado (fictional)');
  await add.getByLabel('Page address').fill('https://example.invalid/rules');
  await expectAccessible(page, 'Add source dialog');
  await capture(page, 'sources-add');
  await add.getByRole('button', { name: 'Add source' }).click();
  await expect(add.getByText('The host example.invalid cannot be resolved')).toBeVisible();
  await expect(add.getByLabel('Page address')).toBeFocused();
  await add.getByRole('button', { name: 'Cancel', exact: true }).click();
  await expect(add).toBeHidden();
  await expect(page.getByRole('button', { name: 'Add source' }).first()).toBeFocused();

  // Edit governance: permit fetching, limit the path, name an identifier. Each list is one entry per line.
  await page.getByRole('button', { name: SOURCE }).click();
  await expect(detail(page).getByText('Not reviewed yet: this check is recorded as unreviewed')).toBeVisible();
  await detail(page).getByRole('button', { name: 'Edit governance' }).click();
  const governance = page.getByRole('dialog', { name: `Governance of ${SOURCE}` });
  await governance.getByLabel('Allowed paths (optional)').fill('rules/');
  await governance.getByRole('button', { name: 'Save governance' }).click();
  await expect(governance.getByText('"rules/" must start with / and contain no spaces.')).toBeVisible();
  await governance.getByLabel('Allowed paths (optional)').fill('/rules/\n\n');
  await governance.getByLabel('Expected identifiers (optional)').fill('  Demo rule 4.1  \n');
  await governance.getByRole('combobox', { name: 'Access' }).click();
  await page.getByRole('option', { name: 'Permitted' }).click();
  await governance.getByLabel('Access note (optional)').fill('Fictional source: terms and robots.txt reviewed for the demo.');
  await governance.getByRole('combobox', { name: 'Class' }).click();
  await page.getByRole('option', { name: 'Administrative rule' }).click();
  await expectAccessible(page, 'Governance dialog');
  await capture(page, 'sources-governance');
  await governance.getByRole('button', { name: 'Save governance' }).click();
  await expect(governance).toBeHidden();
  await expect(detail(page).getByRole('button', { name: 'Edit governance' })).toBeFocused();
  await expect(sourceRow(page)).toContainText('Administrative rule');
  await expect(sourceRow(page).getByTestId('source-health')).toHaveText(/^(Current|Stale)$/);
  await expect(detail(page)).toContainText('/rules/');
  await expect(detail(page)).toContainText('Demo rule 4.1');
  await expect(detail(page)).toContainText('Permitted');
  await expect(detail(page).getByText('Not reviewed yet: this check is recorded as unreviewed')).toHaveCount(0);

  // Check now: one poller reads the list until the check is recorded; the row ends at what it found.
  await detail(page).getByRole('button', { name: 'Check now' }).click();
  await expect(sourceRow(page).getByTestId('source-last-check')).toContainText(/Could not fetch|Failing/, { timeout: 60_000 });
  await expect(page.getByTestId('message')).toContainText(`${SOURCE}: Could not fetch.`);
  const history = detail(page).getByTestId('check-history').getByRole('listitem');
  await expect(history.first()).toContainText('Could not fetch');
  await detail(page).getByText('Why the last check could not fetch').click();
  await expect(detail(page).getByTestId('fetch-detail')).toContainText('example.invalid');
  await expectAccessible(page, 'Rule source detail after a check');
  await capture(page, 'sources-detail', sourceRow(page));

  // Pause: the row says so at once and the schedule stops.
  await detail(page).getByRole('button', { name: 'Pause' }).click();
  await expect(sourceRow(page)).toContainText('Paused');
  await expect(detail(page).getByRole('button', { name: 'Resume' })).toBeVisible();
  await expect(detail(page).getByTestId('source-error')).toHaveCount(0);

  // A reload confirms each change was stored, and expanding reads the history again.
  await page.reload();
  await expect(sourceRow(page)).toContainText('Paused');
  await page.getByRole('button', { name: SOURCE }).click();
  await expect(detail(page).getByTestId('check-history').getByRole('listitem').first()).toContainText('Could not fetch');

  // The audit trail says each of it in a sentence.
  await goTo(page, 'Audit trail');
  const audit = page.getByRole('main');
  await expect(audit).toContainText('Northfield Admin changed the access of a rule source from not reviewed to permitted');
  await expect(audit).toContainText('Northfield Admin asked for a rule source check');
  await expect(audit).toContainText('checked a rule source: it could not be fetched');
  await expect(audit).toContainText('Northfield Admin paused a rule source');
});

test('a reviewer records the legal status of a draft, and the version shows it', async ({ page }) => {
  // A contributor enters a draft for a state no assessment uses; it starts as proposed, with a fictional basis.
  await signIn(page, JORDAN);
  const created = await apiPost(page, '/api/v1/rule-versions', {
    jurisdiction: 'ID', licenseType: 'CLINICAL_MENTAL_HEALTH_COUNSELING', label: IDAHO_LABEL, sourceUrl: 'https://example.invalid/demo/idaho',
    legalStatus: 'PROPOSED', effectiveFrom: '2027-03-01', datesBasis: 'Fictional notice 9', supersedesId: null,
    text: `${IDAHO_LABEL}. Fictional. Prototype data. Not the law of any state.\nRule 1. Degree. A graduate counseling degree.\n`,
  });
  expect(created.status()).toBe(202);
  const { ruleVersionId } = await created.json();
  const programId = await programIdFromUrl(page);
  await page.goto(`/programs/${programId}/rules/${ruleVersionId}`);
  await expect(page.getByRole('heading', { level: 2, name: IDAHO_LABEL })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Record status' })).toHaveCount(0);

  await switchUser(page, PRIYA);
  await page.goto(`/programs/${programId}/rules/${ruleVersionId}`);
  const legal = page.getByTestId('version-legal');
  await expect(legal).toContainText('Proposed');
  await expect(legal).toContainText('2027-03-01');
  await expect(legal).toContainText('Fictional notice 9');
  await expect(legal).not.toContainText(/in force/i);

  await page.getByRole('button', { name: 'Record status' }).click();
  const dialog = page.getByRole('dialog', { name: 'Record status' });
  await dialog.getByRole('combobox', { name: 'Legal status' }).click();
  await page.getByRole('option', { name: 'Final, not yet in effect' }).click();
  // The date picker reads typed keys.
  await dialog.getByLabel('Adopted').pressSequentially('2027-01-15');
  await dialog.getByLabel('Adopted').press('Escape');
  await dialog.getByLabel('Source of the dates').fill('');
  await dialog.getByRole('button', { name: 'Record status' }).click();
  await expect(dialog.getByText('Say where the dates come from: a date needs its basis.')).toBeVisible();
  await dialog.getByLabel('Source of the dates').fill('Fictional bulletin 12, section 3');
  await expectAccessible(page, 'Record status dialog');
  await capture(page, 'record-status');
  await dialog.getByRole('button', { name: 'Record status' }).click();
  await expect(dialog).toBeHidden();
  await expect(page.getByRole('button', { name: 'Record status' })).toBeFocused();
  await expect(legal).toContainText('Final, not yet in effect');
  await expect(legal).toContainText('Adopted2027-01-15');
  await expect(legal).toContainText('Fictional bulletin 12, section 3');
  await expect(legal).toContainText('Effective toNot recorded');
  await expectAccessible(page, 'Rule version legal status');
  await capture(page, 'version-legal', page.getByRole('heading', { level: 2, name: IDAHO_LABEL }));

  await goTo(page, 'Audit trail');
  await expect(page.getByRole('main')).toContainText('Dr. Priya Raman recorded a rule version as final, not yet in effect');
});

test('every action is reached and operated from the keyboard alone', async ({ page }) => {
  await signIn(page, ADMIN);
  await openSources(page);

  // The disclosure opens and closes with Enter and Space.
  const disclose = page.getByRole('button', { name: SOURCE });
  await disclose.focus();
  await page.keyboard.press('Enter');
  await expect(disclose).toHaveAttribute('aria-expanded', 'true');
  await page.keyboard.press('Space');
  await expect(disclose).toHaveAttribute('aria-expanded', 'false');
  await page.keyboard.press('Enter');

  // Tab order: the row's host link, then the detail's Check now, Resume (the source was paused above), Edit governance.
  await page.keyboard.press('Tab');
  await expect(sourceRow(page).getByRole('link', { name: /example\.invalid/ })).toBeFocused();
  const checkNow = detail(page).getByRole('button', { name: 'Check now' });
  const passed: string[] = [];
  for (let i = 0; i < 4 && !(await checkNow.evaluate((b) => b === document.activeElement)); i++) {
    await page.keyboard.press('Tab');
    passed.push(await page.evaluate(() => document.activeElement?.outerHTML.slice(0, 120) ?? 'none'));
  }
  expect(await checkNow.evaluate((b) => b === document.activeElement), `Tab reached: ${passed.join(' | ')}`).toBe(true);
  await page.keyboard.press('Enter');
  await expect(page.getByTestId('message')).toContainText(`Checking ${SOURCE}.`);
  await page.keyboard.press('Tab');
  await expect(detail(page).getByRole('button', { name: 'Resume' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(sourceRow(page)).not.toContainText('Paused');
  await expect(detail(page).getByRole('button', { name: 'Pause' })).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(detail(page).getByRole('button', { name: 'Edit governance' })).toBeFocused();
  await page.keyboard.press('Enter');
  const governance = page.getByRole('dialog', { name: `Governance of ${SOURCE}` });
  await expect(governance).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(governance).toBeHidden();
  await expect(detail(page).getByRole('button', { name: 'Edit governance' })).toBeFocused();
  await expect(sourceRow(page).getByTestId('source-last-check')).toContainText(/Could not fetch|Failing/, { timeout: 60_000 });

  // Add source opens from the keyboard and gives focus back when it closes.
  const add = page.getByRole('button', { name: 'Add source' }).first();
  await add.focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('dialog', { name: 'Add source' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(add).toBeFocused();

  // The state filter moves with the arrow keys.
  await page.getByRole('tab', { name: 'All states' }).focus();
  await page.keyboard.press('ArrowRight');
  await expect(page.getByRole('tab', { name: 'Arizona', exact: true })).toHaveAttribute('aria-selected', 'true');
  await expect(page).toHaveURL(/\?state=AZ$/);
});

test('the sources at 400 px and in the dark theme', async ({ page }) => {
  await page.setViewportSize({ width: 400, height: 860 });
  await signIn(page, ADMIN);
  await openSources(page);
  await page.getByRole('button', { name: SOURCE }).click();
  await expect(detail(page).getByTestId('check-history')).toBeVisible();
  await expectNoSidewaysScroll(page);
  await expectAccessible(page, 'Rule sources at 400 px');
  await page.evaluate(() => document.documentElement.setAttribute('data-theme', 'dark'));
  await expectNoSidewaysScroll(page);
  await expectAccessible(page, 'Rule sources at 400 px, dark');
});
