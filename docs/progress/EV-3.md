### EV-3 — The evaluation lab measures the real-data safeguards

Branch `ev-safeguards`, slot 3. Decisions D-702 to D-707 are in `docs/decisions/EV-3.md`.

**Done**
- `eval/keys/safeguards.yml`: a fictional, dev-only key of seven scenarios and 15 labels: a withdrawn document, a withdrawn course, a
  finding accepted and then withdrawn before a rule re-run, a choose-2 group left with one course, no rule in force on the date, a
  rule version that is only proposed, and a catalog that gives credits as a range. Each is built by the lab through the services
  (an academic export brings the seeded curriculum in as a program; the steps run as the seeded users); nothing writes a table.
- `AnswerKey` has `scenarios` and steps; `eval/keys/schema.json` checks them; `AnswerKey.problems()` checks what a schema cannot.
- `ScenarioBuilder` and `ScenarioExport` build a scenario; `LabService` scores each scenario in a fresh tenant and each key on its own.
- `LabReport` reports each key with its count, rate and Wilson bounds, a scenario breakdown and the lab's notes; `LabThresholds`
  has `keyLimits`, and `eval/lab-thresholds.yml` holds the safeguards key to zero severe false assurance on its own.
- `scripts/eval.sh` gives a lab run a drop folder; CI runs `make eval-lab` after `make eval`; `scripts/eval-diff` tells scenario
  rows apart.
- Tests: `SafeguardsKeyTest` (the key, every scenario's outcome, the reports, the scenario builder's refusals, the mutation test),
  and additions to `AnswerKeysTest`, `LabScorerTest`, `LabThresholdsTest`, `LabReportTest`, `LabServiceTest` and
  `scripts/lib/eval-diff-test.sh`.
- `docs/OPERATIONS.md`: "The safeguards key".

**Results (scripted model, fictional key, not evidence of accuracy)**
- Demo key: severe false assurance 0 / 42 (0.0 %, 95 % Wilson [0.0 %, 8.4 %]).
- Safeguards key: severe false assurance 0 / 15 (0.0 %, 95 % Wilson [0.0 %, 20.4 %]), finding accuracy 11 / 11.
- Mutation (matcher without the withdrawn-course and not-on-every-path downgrades): 3 / 15 severe, run FAIL.

**Not done, and why**
- The generic baseline is not run for a scenario key (it knows nothing of withdrawals or dates); the report says so.
- No holdout version of the key: the labeller wrote the system's seed (D-703).
- No mutation of the document-exclusion SQL (D-656) or of the re-run carry (D-660); the scenarios cover them, a mutation of them
  would be a test of those items.
- AC-2d (in flight, touches `ChangeService`) was not edited; the `withdrawn-after-acceptance` scenario reads the rule-version
  re-run as it is on `main`.
