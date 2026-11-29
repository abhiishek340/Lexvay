import { readFileSync } from 'node:fs';
import { ADMIN, CATALOG_PROGRAM, expect, expectAccessible, signInAs, test } from './support';

/*
 * Text a person cannot see (SEC-11). An administrator uploads the synthetic fixture of the safeguards key whose only ethics
 * text is white lettering on the white of the page. The server records the run at ingest, the page API reports it, and the
 * viewer says in words that part of the page's text is not visible. Runs after the privacy spec: it adds a document to the
 * program the catalog spec made, as that spec does.
 */

const FIXTURE = '../eval/keys/fixtures/hidden-text-syllabus.pdf';

test('the viewer says when part of a page cannot be seen', async ({ page }) => {
  await signInAs(page, ADMIN);
  const programs = await (await page.request.get('/api/v1/programs')).json() as { id: string; name: string }[];
  const programId = programs.find((p) => p.name === CATALOG_PROGRAM)!.id;
  const token = (await page.context().cookies()).find((c) => c.name === 'XSRF-TOKEN')?.value ?? '';

  const upload = await page.request.post(`/api/v1/programs/${programId}/documents`, {
    headers: { 'X-XSRF-TOKEN': token },
    multipart: { file: { name: 'hidden-text-syllabus.pdf', mimeType: 'application/pdf', buffer: readFileSync(FIXTURE) }, kind: 'SYLLABUS', attested: 'true' },
  });
  expect(upload.status()).toBe(202);
  const { documentId } = await upload.json() as { documentId: string };
  await expect.poll(async () => ((await (await page.request.get(`/api/v1/documents/${documentId}`)).json()) as { ingest: { status: string } | null }).ingest?.status,
    { timeout: 60_000 }).toBe('DONE');

  const stored = await (await page.request.get(`/api/v1/documents/${documentId}/pages/1`)).json() as
    { text: string; hiddenSpans: { charStart: number; charEnd: number; reason: string }[] };
  expect(stored.hiddenSpans).toHaveLength(1);
  const [span] = stored.hiddenSpans;
  expect(span.reason).toBe('BACKGROUND_COLOUR');
  expect(stored.text.slice(span.charStart, span.charEnd)).toContain('professional ethics and legal standards for counselors');
  expect(stored.text.slice(0, span.charStart)).not.toContain('professional ethics');

  await page.goto(`/programs/${programId}/dev/document-viewer?document=${documentId}&page=1`);
  const viewer = page.locator('lx-document-viewer');
  await expect(viewer.getByTestId('hidden-note')).toHaveText("Part of this page's text is not visible on the page (the colour of the background)");
  await expectAccessible(page, 'Document viewer, part of the page not visible');
});
