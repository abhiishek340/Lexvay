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
