## UX-3 — Catalog proposals and the missing-evidence list in v3

Branch `ux-catalog`, no migration, decisions D-694 to D-701 in `docs/decisions/UX-3.md`. Folded into `PROGRESS.md` by the
orchestrator when the item merges. No backend change.

## Built

- **Catalog**, step 5 of Program setup (D-694), on AC-3's API. Its line in the step list says "Not read", "N to decide" or
  "N decided", and it is done when every proposal is decided.
  - **Catalog documents**: the program's degree plans and handbooks; Read catalog (administrator, reviewer) calls
    `POST /programs/{id}/catalog-documents/{documentId}/propose`, one poller follows the job, and the row then says "N facts proposed,
    M dropped because their text could not be found", the counts read from the reading's audit entry (D-695, an API gap).
  - **Proposed facts** (`GET /programs/{id}/proposals`), under total credits, required courses, choice groups, practicum and
    internship hours, and course descriptions: the fact in words (a range stays a range, D-696), the file, page and characters and
    the quote in Source Serif 4 as Review shows evidence, the state as a mark and words (D-697), and Accept and Reject for
    administrators and reviewers, one fact at a time (D-698). Reject asks for a reason; a 409 is the server's sentence under the
    row and changes nothing (D-699). An acceptance reads Courses and Program facts again, so what it created is there.
  - **What the documents do not show yet** (`GET /programs/{id}/evidence-manifest`): kind and subject, the reason, and the
    requirements it is needed for, linked to Review; "Nothing missing for the approved requirements" when empty (D-700).
- **Help**: "Proposed fact" (no accept-all) and "Not shown yet" join Program setup's one Help.
- **Shared** (D-701): `ui/evidence-quote.css` (Review's evidence meta and quote rule, unchanged), `documentKindLabel`,
  `core/catalog-api.ts`; in `e2e/support.ts`, `tabTo`, `expectNoSidewaysScroll`, `signInAs`, `openSetupStep`.
- **Docs**: DESIGN.md's screen list has "Catalog"; screenshots in `docs/screens/ux-3/`.

## Tests

- `catalog-model.spec.ts`: wording per kind, the range, grouping, decision states, roles, catalog documents, the reason, the
  reading's line.
- `e2e/catalog.spec.ts` on the seeded stack with axe and the console guard: upload AC-3's synthetic degree plan, read it, see the
  proposals with their quotes, accept a course and see it in Courses, accept the total and see it leave the missing list, a 409
  inline, reject with a reason and accept by keyboard as a reviewer, 400 px and the dark theme, a contributor with no control.
- `e2e/academic.spec.ts`'s footer check at 400 px opens Reject with its reason's message.
- `setup.spec.ts`: Program facts and Readiness are steps 6 and 7.

## Not done

- The reading's counts would better come from the job (a result on `GET /jobs/{id}`): D-695.
- No unit choice on Accept: a course is recorded in semester credits, as a course added by hand is (D-698).
