import { DANA, PRIYA, SCREENSHOTS, allowConsoleErrors, changeRows, expect, expectAccessible, goTo, nav, shoot, signIn, stateTab, test } from './support';

test('Dana Whitfield reviews every California requirement, signs, and sees the audit entries', async ({ page }) => {
  await signIn(page, DANA);

  // Program overview with the permanent "Demo data" meta text, which names the full notice.
  await expect(page.getByRole('heading', { level: 1, name: 'M.S. Clinical Mental Health Counseling' })).toBeVisible();
  await expect(page.getByRole('banner').getByText('Demo data', { exact: true })).toBeVisible();
  await expect(page.getByRole('note', { name: /^Demo data\. .*invented for this prototype/ })).toBeVisible();
  await expect(page.getByRole('table', { name: 'States' })).toBeVisible();
  await expect(page.getByTestId('state-row-CA')).toContainText('California');
  await expectAccessible(page, 'Program overview');

  // Review, California, under reduced motion: every step below asserts at once, never waiting for an animation.
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.setViewportSize({ width: 1440, height: 900 });
  await goTo(page, 'Review');
  await expect(nav(page, 'Review')).toHaveAttribute('aria-current', 'page');
  await stateTab(page, 'CA').click();
  await expect(page.getByTestId('requirement-heading')).toHaveAttribute('data-ref', /^CA-/);
  const progress = page.getByTestId('progress');
  await expect(progress).toHaveText(/of 8 decided/);
  // The tab names the state; its "0 of 8" count is its description.
  await expect(stateTab(page, 'CA')).toHaveAccessibleDescription(/^\d of 8 decided$/);
  // "Sign California" appears only once every requirement is decided.
  await expect(page.getByRole('button', { name: 'Sign California' })).toHaveCount(0);
  await expectAccessible(page, 'Review at 1440 px');
  const note = page.getByLabel('Note', { exact: true });
  let gapNoteChecked = false;

  for (let done = 0; done < 8; done++) {
    await expect(progress).toHaveText(`${done} of 8 decided`);
    const finding = (await page.getByTestId('proposed-finding').textContent()) ?? '';
    const ref = (await page.getByTestId('requirement-heading').getAttribute('data-ref')) ?? '';
    if (finding.includes('Evidence missing')) {
      // Gap opens the note in place with the cursor in it; a gap without a note is refused inline.
      await page.getByRole('button', { name: 'Gap', exact: true }).click();
      await expect(note).toBeFocused();
      await page.getByRole('button', { name: 'Confirm gap' }).click();
      await expect(page.getByText('Confirming a gap requires a note')).toBeVisible();
      if (!gapNoteChecked) {
        await expectAccessible(page, 'Review with the gap note open');
        gapNoteChecked = true;
      }
      await note.fill('No telehealth content appears anywhere in the curriculum documents.');
      await page.getByRole('button', { name: 'Confirm gap' }).click();
    } else if (finding.includes('Ambiguous')) {
      await page.getByRole('button', { name: 'Add note' }).click();
      await note.fill('Only an elective covers this; please send the required-course coverage.');
      await page.getByRole('button', { name: 'Request evidence' }).click();
    } else {
      await page.getByRole('button', { name: 'Accept evidence' }).click();
    }
    // The decision has landed at once: announced, counted, the row's one status mark replaced, the next one open.
    await expect(page.getByTestId('message')).toContainText(`${ref}:`);
    await expect(progress).toHaveText(`${done + 1} of 8 decided`);
    const row = page.getByRole('region', { name: 'Requirements' }).getByRole('button').filter({ hasText: new RegExp(`^${ref}(?!\\d)`) });
    await expect(row).toContainText(/, (accepted|evidence requested|gap confirmed)$/);
    if (done < 7) {
      await expect(page.getByTestId('requirement-heading')).not.toHaveAttribute('data-ref', ref);
    }
    // Reduced motion removes the motion: nothing is left running once the decision has landed.
    expect(await page.evaluate(() => document.getAnimations().filter((a) => a.playState === 'running').length)).toBe(0);
  }
  await expect(progress).toHaveText('8 of 8 decided');
  await expect(stateTab(page, 'CA')).toHaveAccessibleDescription('8 of 8 decided');

  // Sign with the dialog's radio list of three outcomes; Sign stays disabled until one is chosen.
  const signButton = page.getByRole('button', { name: 'Sign California' });
  await expect(signButton).toBeEnabled();
  const dialog = page.getByRole('dialog', { name: 'Sign California' });
  // At 400 px the signing action has a row of its own and the dialog puts the seal preview above the list.
  await page.setViewportSize({ width: 400, height: 860 });
  await signButton.click();
  await expect(dialog.getByRole('radio')).toHaveCount(3);
  await expectAccessible(page, 'Signing dialog at 400 px');
  await dialog.getByRole('button', { name: 'Cancel' }).click();
  await expect(dialog).toBeHidden();
  await page.setViewportSize({ width: 1440, height: 900 });
  await signButton.click();
  await expect(dialog.getByText('Determined to meet', { exact: true })).toBeVisible();
  await expect(dialog.getByText('Determined not to meet', { exact: true })).toBeVisible();
  await expect(dialog.getByText('No determination made', { exact: true })).toBeVisible();
  await expect(dialog.getByRole('radio')).toHaveCount(3);
  await expect(dialog.getByRole('button', { name: 'Sign', exact: true })).toBeDisabled();
  // Nothing is signed yet, so the seal preview says nothing to assistive technology.
  await expect(dialog.getByRole('img', { name: /^Signed by/ })).toHaveCount(0);
  await expectAccessible(page, 'Signing dialog');
  await dialog.getByText('Determined not to meet', { exact: true }).click();
  await expect(dialog.getByRole('radio', { name: 'Determined not to meet' })).toBeChecked();
  // The preview seal now shows the choice, but it names nothing: the radio is the only thing with that label, and no
  // image claims a signature before the server has made one.
  await expect(dialog.locator('lx-seal.lx-seal-preview')).toHaveAttribute('aria-hidden', 'true');
  await expect(dialog.getByLabel('Determined not to meet')).toHaveCount(1);
  await expect(dialog.getByRole('img', { name: /^Signed by/ })).toHaveCount(0);
  await expectAccessible(page, 'Signing dialog with an outcome chosen');
  await dialog.getByRole('button', { name: 'Sign', exact: true }).click();
  await expect(page.getByTestId('message')).toContainText('Determination for CA signed by Dana Whitfield');
  // The seal appears in the dialog, named in one sentence; Done takes the focus.
  const signedDialog = page.getByRole('dialog', { name: 'Signed' });
  await expect(signedDialog.getByRole('img', { name: /^Signed by Dana Whitfield on .+: determined not to meet$/ })).toBeVisible();
  await expect(signedDialog.getByRole('button', { name: 'Done' })).toBeFocused();
  await expectAccessible(page, 'Signed seal');
  if (SCREENSHOTS) {
    await shoot(page, 'ui2-2-signed-1440');
  }
  await signedDialog.getByRole('button', { name: 'Done' }).click();
  await expect(signedDialog).toBeHidden();
  await expect(page.getByTestId('sign-bar')).toContainText('Determined not to meet');
  await expect(page.getByTestId('sign-bar').getByRole('img', { name: /^Signed by Dana Whitfield/ })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Sign California' })).toHaveCount(0);
  await expect(page.getByRole('group', { name: 'Decision' })).toHaveCount(0);
  await page.emulateMedia({ reducedMotion: 'no-preference' });

  // Other screens render and pass the accessibility check.
  await goTo(page, 'Changes');
  await expect(page.getByRole('heading', { level: 1, name: 'Changes' })).toBeVisible();
  await expect(changeRows(page).first()).toBeVisible();
  await expectAccessible(page, 'Changes');

  // The report opens on the first state, a draft; California now carries the seal of Dana's signature.
  await goTo(page, 'Evidence report');
  await expect(page.getByRole('heading', { level: 1, name: 'Evidence report' })).toBeVisible();
  await expect(page.getByRole('note', { name: 'Draft. Not a determination.' })).toBeVisible();
  await stateTab(page, 'CA').click();
  await expect(page.getByRole('img', { name: /^Signed by Dana Whitfield on .+: determined not to meet$/ })).toBeVisible();
  await expect(page.getByRole('list', { name: '8 requirements' }).getByRole('listitem')).toHaveCount(8);
  await expectAccessible(page, 'Evidence report');

  // Audit trail: one sentence per entry, naming the people.
  await goTo(page, 'Audit trail');
  const audit = page.getByRole('main');
  await expect(audit).toContainText('Dana Whitfield signed California: determined not to meet');
  await expect(audit).toContainText(/Dana Whitfield (accepted|confirmed a gap on|requested evidence for) CA-\d+/);
  await expect(page.getByRole('link', { name: 'Download CSV' })).toHaveCount(0);
  await expectAccessible(page, 'Audit trail');

  // The Action chip asks the server for that action only; the entry's details open in place.
  await page.getByRole('combobox', { name: 'Action' }).click();
  await page.getByRole('option', { name: 'Determination signed' }).click();
  const entries = audit.getByRole('listitem');
  await expect(entries).toHaveCount(1);
  await entries.getByRole('button').click();
  await expect(entries).toContainText('Determined not to meet');
  await expect(entries).toContainText('Versions hash');

  // The screens never use the forbidden phrases.
  const text = (await page.locator('body').innerText()).toLowerCase();
  for (const forbidden of [['compl', 'iant'].join(''), ['meets requ', 'irements'].join('')]) {
    expect(text).not.toContain(forbidden);
  }
});

test('the review tabs are keyboard operable and the sign-in page is accessible', async ({ page }) => {
  await page.goto('/login');
  await expectAccessible(page, 'Sign in');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByText('Enter your email and password.')).toBeVisible();
  await page.getByLabel('Email').fill(PRIYA);
  await page.getByLabel('Password').fill('wrong password');
  // Chromium logs the 401 the wrong password is answered with.
  allowConsoleErrors(page, /status of 401.*\/api\/v1\/auth\/login/);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByText('Email or password is incorrect.')).toBeVisible();
  await expectAccessible(page, 'Sign in with an error');

  await signIn(page, PRIYA);
  await goTo(page, 'Review');
  // The state tabs are listed alphabetically: Arizona, California, Colorado, Texas, Utah.
  await stateTab(page, 'AZ').focus();
  await page.keyboard.press('ArrowRight');
  await expect(stateTab(page, 'CA')).toHaveAttribute('aria-selected', 'true');
  // California is signed: the header carries its seal and there is no decision bar.
  await expect(page.getByTestId('sign-bar').getByRole('img', { name: /^Signed by Dana Whitfield/ })).toBeVisible();
  await expect(page.getByRole('group', { name: 'Decision' })).toHaveCount(0);
  await page.keyboard.press('End');
  await expect(stateTab(page, 'UT')).toHaveAttribute('aria-selected', 'true');
  // Utah still has requirements to decide, so there is nothing to sign yet.
  await expect(page.getByTestId('requirement-heading')).toHaveAttribute('data-ref', /^UT-/);
  await expect(page.getByRole('button', { name: /^Sign / })).toHaveCount(0);
});

test('keyboard shortcuts move through the list and record a decision', async ({ page }) => {
  await signIn(page, PRIYA);
  await goTo(page, 'Review');
  await stateTab(page, 'TX').click();
  const heading = page.getByTestId('requirement-heading');
  await expect(heading).toHaveAttribute('data-ref', /^TX-/);
  const progress = page.getByTestId('progress');
  await expect(progress).toHaveText(/^0 of \d+ decided$/);
  const first = await heading.getAttribute('data-ref');

  // Shortcuts act when focus is outside text fields: move focus to the list first.
  await page.locator('.lx-row[aria-current="true"]').focus();
  await page.keyboard.press('j');
  await expect(heading).not.toHaveAttribute('data-ref', first ?? '');
  const second = await heading.getAttribute('data-ref');
  await page.keyboard.press('k');
  await expect(heading).toHaveAttribute('data-ref', first ?? '');

  // ? opens the screen's one Help, whose list ends with the keys; Escape closes it.
  await page.keyboard.press('?');
  const help = page.getByRole('dialog', { name: 'Help' });
  await expect(help).toContainText('Accept evidence');
  await expect(help).toContainText('Proposed finding');
  await expectAccessible(page, 'Review help with the keys');
  await page.keyboard.press('Escape');
  await expect(help).toBeHidden();

  // A accepts the current requirement, announces it, and opens the next one that needs a decision. Motion is on here:
  // the row's mark fades in, nothing slides, and keys pressed at once act at once.
  await page.locator('.lx-row[aria-current="true"]').focus();
  await page.keyboard.press('a');
  await expect(page.getByTestId('message')).toContainText(`${first}: Accepted.`);
  await expect(progress).toHaveText(/^1 of \d+ decided$/);
  await expect(heading).toHaveAttribute('data-ref', second ?? '');
  await page.keyboard.press('k');
  await expect(heading).toHaveAttribute('data-ref', first ?? '');
  await page.keyboard.press('j');
  await expect(heading).toHaveAttribute('data-ref', second ?? '');
  await expect(page.locator('.p-toast')).toContainText(`Accepted: ${first}`);

  // G opens the note in place with the cursor in it, and letters typed there are text, not shortcuts.
  const note = page.getByLabel('Note', { exact: true });
  await expect(note).toHaveCount(0);
  await page.keyboard.press('g');
  await expect(note).toBeFocused();
  await expect(page.getByRole('button', { name: 'Confirm gap' })).toBeVisible();
  await page.keyboard.type('ja');
  await expect(note).toHaveValue('ja');
  await expect(progress).toHaveText(/^1 of \d+ decided$/);
  // Escape keeps a note with words in it; emptied, Escape closes it and focus returns to Gap.
  await page.keyboard.press('Escape');
  await expect(note).toBeFocused();
  await note.fill('');
  await page.keyboard.press('Escape');
  await expect(note).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Gap', exact: true })).toBeFocused();
});

test('at 400 px the review screen fits without horizontal page scroll', async ({ page }) => {
  await page.setViewportSize({ width: 400, height: 860 });
  await signIn(page, PRIYA);
  await goTo(page, 'Review');
  await stateTab(page, 'UT').click();
  await expect(page.getByTestId('requirement-heading')).toHaveAttribute('data-ref', /^UT-/);
  await expect(page.getByRole('button', { name: 'Accept evidence' })).toBeVisible();
  // The decision bar stays at the foot of the window while the page scrolls under it.
  await page.locator('main').evaluate((main) => main.scrollTo(0, main.scrollHeight / 2));
  await expect(page.getByRole('group', { name: 'Decision' })).toBeInViewport();
  const overflow = await page.evaluate(() => {
    const main = document.querySelector('main')!;
    return { page: document.documentElement.scrollWidth - window.innerWidth, main: main.scrollWidth - main.clientWidth };
  });
  expect(overflow.page).toBeLessThanOrEqual(0);
  expect(overflow.main).toBeLessThanOrEqual(0);
  await expectAccessible(page, 'Review at 400 px');
});

test('what a determination does not assess is listed beside the requirements, in Review and in the report', async ({ page }) => {
  // The seed's rules are all program education, so the server's answer gains one requirement of a condition after the degree here;
  // the server's own listing (scope, citation, report, package) is covered by the backend tests (LAW-3).
  await page.route('**/assessments/*/mappings*', async (route) => {
    const response = await route.fetch();
    const view = await response.json();
    view.notAssessed = [{ jurisdiction: 'CA', ref: 'CA-9', title: 'Examination', text: 'a passing score on the national counselor examination',
      scope: 'POST_DEGREE', scopeLabel: 'After the degree', scopeBasis: 'Section 5: taken after the degree' }];
    await route.fulfill({ response, json: view });
  });
  await signIn(page, PRIYA);
  await goTo(page, 'Review');
  await stateTab(page, 'CA').click();
  const review = page.getByRole('region', { name: 'Requirements' }).getByTestId('not-assessed');
  await expect(review.getByText('Not assessed by this determination')).toBeVisible();
  await expect(review.getByText('a passing score on the national counselor examination')).toBeHidden();
  await review.getByText('Not assessed by this determination').click();
  await expect(review).toContainText('CA-9');
  await expect(review).toContainText('After the degree');
  await expect(review).toContainText('Basis: Section 5: taken after the degree');
  await expect(page.getByTestId('progress')).toHaveText(/of 8 decided/);
  await expectAccessible(page, 'Review with what is not assessed');

  await goTo(page, 'Evidence report');
  await stateTab(page, 'CA').click();
  const report = page.getByRole('region', { name: 'Not assessed by this determination' });
  await expect(report.getByRole('heading', { level: 3, name: 'Not assessed by this determination' })).toBeVisible();
  await expect(report).toContainText('CA-9');
  await expect(report).toContainText('a passing score on the national counselor examination');
  await expect(page.getByRole('list', { name: '8 requirements assessed' }).getByRole('listitem')).toHaveCount(8);
  await expectAccessible(page, 'Evidence report with what is not assessed');
});

test('the Changes log lists the seeded changes and re-runs matching from the course row', async ({ page }) => {
  await signIn(page, PRIYA);
  await goTo(page, 'Changes');
  const rule = changeRows(page).filter({ hasText: 'Colorado rules changed from 2026 to 2026 revision 2' });
  const course = changeRows(page).filter({ hasText: 'COUN 625 changed from catalog year 2026-27 to 2027-28' });
  await expect(rule).toHaveCount(1);
  await expect(course).toHaveCount(1);
  await expect(page.getByRole('heading', { level: 2, name: 'Today' })).toBeVisible();
  const details = course.getByRole('button', { name: /^COUN 625 changed/ });
  await expect(details).toHaveAttribute('aria-expanded', 'false');
  await details.click();
  await expect(details).toHaveAttribute('aria-expanded', 'true');
  await expect(course).toContainText('Replaced by');
  await expectAccessible(page, 'Changes with events');

  // Job status answers are held back a little, so the row's progress is on screen long enough to see.
  await page.route('**/api/v1/jobs/*', async (route) => {
    await new Promise((resolve) => setTimeout(resolve, 400));
    await route.continue();
  });
  await course.getByRole('button', { name: 'Re-run matching' }).click();
  await expect(course.getByTestId('rerun-progress')).toBeVisible();
  await expect(course).toContainText('Handled', { timeout: 60_000 });
  await expect(page.getByTestId('message')).toContainText('COUN 625, new catalog year handled');
  await expect(page.locator('.p-toast')).toContainText('Re-run finished');
  await expect(course.getByRole('button', { name: 'Re-run matching' })).toHaveCount(0);
});
