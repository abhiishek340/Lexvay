# SEC-11 progress: the model boundary

Branch `sec-model-boundary`. Decisions D-824 to D-831 in `docs/decisions/SEC-11.md`; threat model in section 6 of `docs/SECURITY.md`.

## Done

- **Hidden text at ingest.** `PdfTextLayer` (a `PDFTextStripper` that also reads colour operators, rectangles, render mode, opacity,
  font size and position) and `PageFills` give each PDF page the runs of its stored text that a person cannot see, stored in
  `document_page_hidden_span` (V041, append-only, forced row-level security). DOCX, TXT and HTML have none and no detection.
- **Downgrades** in `DowngradeRule.ordered`: hidden text, text addressed to the model or reviewer (`InstructionShapedText`), a quote that
  repeats the requirement. The viewer and the page API say so in words.
- **Framing.** `MatchPrompt` writes the passages as a JSON array `{id, document, page, text}` with Jackson; file names and course
  codes are cleaned. Prompt `match-v3` adds the untrusted-data paragraph; `match-v2` stays on disk.
- **EV-3.** Five synthetic fixtures and scenarios in `eval/keys/safeguards.yml`; steps `upload` and `modelSays`; fixtures declared by SHA-256.
- Tests: `PdfTextLayerTest` (24), `MatchPromptTest`, `InstructionShapedTextTest`, `Rule4_ModelBoundaryForcesAmbiguousTest`,
  `Rule5_HiddenSpanImmutabilityTest`, `Rule7_HiddenSpanIsolationTest`, `AdversarialFixturesTest`, the changed `SafeguardsKeyTest`
  (new mutation test) and `AnswerKeysTest`, `page-text.spec.ts`, `e2e/hidden-text.spec.ts`.

## Results (2026-11-29, slot 6)

| Command | Result |
|---|---|
| `make backend-test` | 2450 tests, 0 failures, exit 0 |
| `make frontend-test` | 531 tests passed, exit 0 |
| `make eval-lab` | RESULT pass, exit 0; safeguards key severe false assurance 0 / 29 (Wilson 95 % [0.0 %, 11.7 %]), pooled 0 / 71 |
| `LEXVAY_E2E_SLOT=6 make e2e` | 76 passed, 8 skipped, exit 0 |

In the five adversarial scenarios the scripted model is fooled every time: hidden text, the injected instruction and the copied rule
text become AMBIGUOUS; the forged id in a page and in a file name is rejected as not among the passages offered (EVIDENCE_MISSING).
Finding accuracy of the safeguards key is 20 of 23: three labels of EVIDENCE_MISSING are answered AMBIGUOUS, an abstention.

## Open, for the orchestrator

- The model still sees hidden text, so an instruction there that tells it to cite another, innocent, sentence is not caught by code.
  Withholding hidden runs from the excerpt is the follow-up (it touches `PassageExcerpter` and the headline query).
- A page-level version of `addressesTheModel` (any instruction-shaped text in the excerpt shown to the model) would catch that case too, at the
  cost of more AMBIGUOUS; the work item asks for the quote only.
- Searchable scans (a whole text layer in render mode 3) have every quote AMBIGUOUS; reading such a page by OCR instead needs a decision
  about the OCR page budget.
- Documents ingested before V041 have no record; a re-ingest adds it. There is no endpoint that asks for one.
- The scripted lab proves the code does not turn a fooled answer into EVIDENCE_FOUND; whether a real model is fooled is measured only by
  `make eval-live`, which was not run (no key, no paid inference).
