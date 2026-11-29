## LIB-1 — Static primitives

Branch `lib-1-static`, frontend only, no migration, decisions D-736 to D-739 in `docs/decisions/LIB-1.md`. Folded into
`PROGRESS.md` by the orchestrator when the item merges.

## Built

- **`ui/button.css`** (D-736): `lx-btn` and its variants on native `<button>` and `<a>`: `lx-btn-outlined`,
  `lx-btn-secondary`, `lx-btn-text`, `lx-btn-link`, `lx-btn-danger` and `lx-btn-lg`. Busy is `[disabled]` plus
  `[attr.aria-busy]`.
- **`ui/message.ts`** (D-737): `<lx-message severity="error|warn" size="small">`. An error is `role="alert"` and a notice is
  `role="status"`. It draws words only, and keeps `id`, `class` and `data-testid="message"`.
- **`ui/input.css`, `ui/radio.css`, `ui/skeleton.css`** (D-738):
  - `lx-input` on `<input>` and `<textarea>`, invalid by `aria-invalid`;
  - `cdkTextareaAutosize` on the one growing textarea (requirement text);
  - `lx-icon-field` and `lx-input-icon` for the People search and Setup's passwords;
  - `lx-radio` for the signing outcomes;
  - `lx-skeleton` bars, also used by `ui/skeleton-rows.ts`.
- **`styles.css`** (D-739): the `primitives` cascade layer after `primeng` and `lexvay`, so a screen's own CSS still wins.
  Link colour stays off link buttons.
- **The sweep.** 114 imports from `primeng/button`, `message`, `skeleton`, `inputtext`, `textarea`, `iconfield`,
  `inputicon` and `radiobutton` came out of 41 files, and none is left. The templates were rewritten by a script that
  parses each tag and maps the attributes:
  - `severity`, `[outlined]`, `[text]`, `[link]` and `size` become classes;
  - `[loading]` becomes `[disabled]` and `[attr.aria-busy]`;
  - `[invalid]` becomes `[attr.aria-invalid]`;
  - `fluid` is dropped (every field fills);
  - `pButtonLabel` spans are unwrapped.

  The three `<p-button>`s, the radios and two bound variants were edited by hand. The variants are Run assessment,
  outlined once an assessment has finished, and Copy link, outlined until it is copied.
- **Selectors that named PrimeNG classes** were moved to the primitives: the decision bar, the document viewer's icon
  buttons, the report's title row, the report check's copy button and the sign-in column. Three loading containers
  called `lx-skeleton` were renamed `lx-loading`.
- **Token sets nothing renders** were dropped (D-739). `theme/skeleton-tokens.ts`, `changes-theme.ts` and
  `overview-theme.ts` are deleted. `message-tokens.ts` stays for FileUpload's own message.
- **DESIGN.md** "Buttons" and "Inputs" name the classes and the outlined button the app already used. The input border is
  `line-control`, as the token table already said.

## Tests

- `src/app/ui/primitives.spec.ts` (18 tests) covers:
  - buttons: the tab order, the accessible name, form submission, the busy and disabled state that can be neither
    pressed nor focused, and links that stay links;
  - inputs: the label, ngModel both ways, `aria-invalid` and `aria-describedby` on and off, disabled, and CDK
    autosize;
  - the radio group: model to checked, choice by label, disabled, `aria-invalid`;
  - the skeleton status and its hidden bars;
  - for each stylesheet, the sizes and the states DESIGN.md asks for, from tokens only, with the focus ring left to the
    global one.
- `src/app/ui/message.spec.ts` (5 tests): the role by severity, the attributes the host keeps, the small size, and that a
  message is plain text with no control of its own.
- `src/app/source-scan.spec.ts`: no file in `src`, theme included, imports the replaced modules or keeps `pButton`,
  `pInputText`, `pTextarea`, `<p-message>`, `<p-skeleton>`, `<p-iconfield>` or `<p-radiobutton>`.
- No end-to-end selector named these PrimeNG classes, so none needed replacing. The suite exercises every primitive on
  its real screens under axe.

## Screenshots

The screenshot suite (`LEXVAY_SCREENSHOTS=1 LEXVAY_E2E_SLOT=3 make e2e`) ran on `main` (37456534, LIB-0 merged) and on
this branch. All 534 PNGs under `docs/screens`, subfolders included, were compared pixel by pixel, decoded in Python
with LIB-0's approach. Each differing file was cropped with the changed pixels marked and inspected.

- **410** are byte-identical. They include sign-in, the program list, the overview and its Run assessment button,
  People and both person dialogs, Requests and its drawer, Coverage, Rules (list, approve, compare, new version), the
  Sources and Academic sources tables, their add and governance dialogs, every Program setup step, the decision bar and
  the report's title row.
- **124** differ. Their causes:
  - **Content that changes on every run (98):** times in Audit trail, Changes, Register, Review's evidence and the
    sources' "last check"; signing times; the versions hash and SHA-256 values in the report and the report check; the
    one-time setup link.
  - **Timing (5):**
    - a toast caught or not (Review's gap note at 400 px);
    - the add-source dialog of `ux-2` caught before or after its license type and meta line loaded;
    - the command palette's list, a fraction of a pixel of scroll (LIB-0 saw the same).
  - **Anti-aliasing (11):** a channel delta of 1 or 2 in at most 73 pixels: a textarea's resize corner, a hairline under
    a dialog field.
  - **The signing radios (8):** the checked radio is now a native input whose 10 px dot is an inset shadow, where PrimeNG
    scaled a div. Same size, colours and position; 43 edge pixels of the ring anti-alias differently.
  - **The requirement editor (4, D-738):** the one autosizing textarea is now sized by `cdkTextareaAutosize`. PrimeNG set
    its border box to the scroll height, which left the box 2 px shorter than its text and padding and clipped them. The
    CDK sizes the content box, so the field is 2 px taller per row and the rows below move down.
- Two differences the first comparison found were fixed rather than explained:
  - every button and field had moved its glyphs by a fraction of a pixel, because they inherited the body's tabular
    figures (D-736);
  - text near a message was repainted, because the message's finished animation kept a compositing layer (D-737).

The screenshots are not committed again: apart from the editor's 2 px, nothing changed.
