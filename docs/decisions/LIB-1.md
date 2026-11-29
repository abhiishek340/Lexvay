### LIB-1 — Static primitives (D-736 to D-739)

Work item LIB-1 in `docs/ROADMAP.md`, the second step of D-732. Folded into `DECISIONS.md` by the orchestrator when the item
merges. Frontend only. PrimeNG's Button, Message, Skeleton, InputText, Textarea, IconField, InputIcon and RadioButton are
gone from every file; nothing on screen changes except where D-736 and D-738 say so.

**D-736 — `lx-btn` is a set of classes on a native `<button>` or `<a>`, not a directive or a component.** The platform
already gives a button everything PrimeNG's `pButton` added behaviour for: focus, Enter and Space, `type` and `form`, the
`disabled` state. A link stays a link. `frontend/src/app/ui/button.css` draws the variants the preset drew:
- `lx-btn`: the primary button, an ink fill with paper words (the preset's `primary`).
- `lx-btn-outlined`: transparent, with a 1 px `line-strong` border. It is the preset's `outlined` and the most common
  button in the app (Cancel, Check now, Download CSV).
- `lx-btn-secondary`: the same border on `surface` (the preset's filled `secondary` and `danger`).
- `lx-btn-text`: the ghost, words only, `sunken` under the pointer.
- `lx-btn-link`: accent words, underlined under the pointer.
- `lx-btn-danger`: `missing` words on a secondary, outlined or text button (destructive).
- `lx-btn-lg`: 36 px, the single primary action of a screen.

Other rules:
- Hover and press darken only an enabled button. Disabled is 60 % opacity, as before.
- Busy is `[disabled]` with `[attr.aria-busy]`. PrimeNG's `[loading]` made the directive inert without saying so, and
  made the component draw a spinner. Nothing spins now: DESIGN.md allows no looping motion, and the three buttons that
  spun (Sign in, Set password, Run assessment on the overview) only did so while their request was in flight.
- Icons go only in a button without visible words, which carries an `aria-label` (DESIGN.md).
- The words keep Inter's proportional figures (`font-variant-numeric: normal`), as PrimeNG's buttons and fields drew
  them: the browser's form-control font reset them, while the body sets tabular figures. Inheriting the body's figures
  moved glyphs by a fraction of a pixel in every button and field. Whether controls should use tabular figures is a
  DESIGN.md question for a later item, not a side effect of this one.
- There is no small class. The preset's `small` drew exactly the default (same font size and padding), so
  `size="small"` maps to the plain class.

**Rejected:**
- An `lxBtn` attribute directive with inputs: JavaScript for what classes say, and nothing more to type-check.
- An `lx-button` component: it adds a host element inside flex rows and breaks `form="…"` and native submission.
- A small class identical to the default.

**D-737 — `lx-message` is a component whose role follows its severity, and it draws words only.**
`frontend/src/app/ui/message.ts`, used as `<lx-message severity="error" size="small">…</lx-message>`:
- **Role.** `error` is `role="alert"`, announced at once. `warn` is `role="status"`, announced politely. The notices are
  the sign-in notice, the "shown once" note under a setup link, the elective note in Review's evidence pane, a
  mismatched figure in the facts step, and a stored quote that no longer matches its page. PrimeNG gave every message `role="alert"` with `aria-live="polite"`,
  which contradict each other.
- **Look.** No fill, box or icon, as DESIGN.md "States and feedback" asks ("Errors: inline next to what failed, `missing`
  text, the server's message"). Error words are in `missing`; anything else is in `ink-2`.
- **Size.** 13/20 by default; `size="small"` is 12/20 under the field it explains. These are the sizes the message tokens
  gave.
- **Variant.** There is no `variant` input. PrimeNG's `simple` and default variants drew the same once the Lexvay tokens
  removed padding, fill and border.
- **Attributes.** The host keeps whatever it is given: `id` for `aria-describedby`, `class`, and `data-testid="message"`.
- **Motion.** It appears with the 180 ms fade and 4 px rise, not PrimeNG's 300 ms height animation. The animation fills
  only backwards: a finished transform animation that still fills keeps the words and what follows them on a
  compositing layer, which repaints their anti-aliasing.
- **No status mark beside the words.** The work-item brief asked for "a mark plus a word". DESIGN.md's status marks are
  for the state of a record (evidence found, a gap, blocked), and a message is a sentence about what just happened, and
  its words are what carry it. A mark would also change about a hundred messages on screen in an item whose exit
  criterion is that nothing looks different. If a mark is wanted, it is a DESIGN.md change first; this component can then
  take it in one place.
- The FileUpload that PrimeNG still draws (report check, Documents step) renders its own `p-message` for a refused file.
  So `theme/message-tokens.ts` stays, registered only by those two chunks, until the FileUpload goes (LIB-6, LIB-12).

**D-738 — Text fields, textareas, the icon field, radio buttons and skeleton bars are CSS on native elements.**
`ui/input.css`, `ui/radio.css` and `ui/skeleton.css`:
- **`lx-input`** goes on an `<input>` or a `<textarea>` and always fills its field (every use was `fluid`). It is 32 px,
  on `surface`, with a 1 px `line-control` border, `ink-2` under the pointer and `accent` in focus. The 2 px accent
  focus ring stays the one every element draws (`styles.css`), as it was over PrimeNG's field ring.
- **Invalid** is `aria-invalid="true"`, which also draws the border in `missing`. PrimeNG's `[invalid]` only drew the
  border and announced nothing. Every field already named its message with `aria-describedby`.
- **Disabled** is `sunken` with `ink-2` words.
- **Autosize.** The one autosizing textarea (a requirement's text while the list is edited) uses
  `cdkTextareaAutosize`. The CDK sets the height of the content box, so that textarea is `content-box` and stretches
  across its field.
- **`lx-icon-field`** with `lx-input-icon` places a 16 px icon 12 px from the edge and keeps the text 40 px clear of it.
  It is used by the People search and the two password fields of Setup.
- **`lx-radio`** is a native `<input type="radio">`: 18 px with an `ink-2` ring. Checked, it is ink around a 10 px paper
  dot, drawn as an inset shadow. It is invalid by `aria-invalid` and `sunken` when disabled. Arrow keys between the
  outcomes and `<label for>` come from the platform.
- **`lx-skeleton`** is a block in `sunken`, 4 px radius, `width: 100%` and `height: 1rem` unless a `style` gives the bar
  its size, `aria-hidden`, inside the one `role="status"` that names what loads. PrimeNG's bar carried an infinitely
  animated `::after` overlay. The overlay was invisible, since the shimmer colour was transparent, and the bar had no
  `position: relative`, so it spread over its container. It is gone.
- Three loading containers that used the class name `lx-skeleton` (Home, Requests, Coverage) are now `lx-loading`.

**D-739 — The primitives sit in a cascade layer of their own, and the token sets nothing renders go.**
- **Layer.** `styles.css` declares `@layer primeng, lexvay, primitives` and imports `ui/button.css`, `ui/input.css`,
  `ui/radio.css` and `ui/skeleton.css` into `primitives`. A screen's own CSS is unlayered, so it still wins over a
  primitive whatever its specificity, exactly as it won over PrimeNG. Selectors that named PrimeNG's classes now name
  the primitives: the decision bar, the document viewer, the report's title row, the report check's copy button and the
  sign-in column. `a:not(.p-button, .lx-btn)` keeps link colour off link buttons.
- **Token sets.** No chunk renders these any more, so their PrimeNG token sets are no longer registered:
  - Message, except where FileUpload draws one;
  - Skeleton, Textarea and RadioButton everywhere;
  - InputText and IconField where nothing draws them (People, Academic sources). Select filters, passwords and number
    and date fields still need InputText, so it stays elsewhere.

  `theme/skeleton-tokens.ts`, `screens/changes/changes-theme.ts` and `screens/overview/overview-theme.ts` are deleted.
  `styles.css` drops `.p-button-lg`, `a.p-button` and `textarea.p-inputtext`. The `.p-button` refinements stay for the
  buttons PrimeNG draws inside its own dialogs, confirmations and file uploads (LIB-2, LIB-6).
- **Tests.**
  - `ui/primitives.spec.ts` checks each piece's markup on a real form (focus and the tab order, submission, ngModel both
    ways, `aria-invalid` and `aria-describedby`, disabled and busy, the radio group and its labels) and its stylesheet's
    states against DESIGN.md.
  - `ui/message.spec.ts` checks the role by severity and the attributes the host keeps.
  - `source-scan.spec.ts` fails on any import of the replaced modules or any `pButton`, `pInputText`, `pTextarea` or
    `<p-message>` left in `src`, theme included.
  - The end-to-end suite runs every screen under axe.

**Rejected:**
- Unlayered primitives: `.lx-btn:not(:disabled):is(:hover, :active)` would outrank a screen's single-class rules.
- Leaving the dead registrations to LIB-12: they keep the component CSS variables alive, and with them a reason to
  think the components are still used.
