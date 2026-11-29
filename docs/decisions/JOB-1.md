### JOB-1 — A job's view carries a typed result; the Catalog step uses it (D-716 to D-719)

Work item JOB-1 in `docs/ROADMAP.md` ("Follow-ups recorded from reviews", raised by D-695). Folded into `DECISIONS.md` by the
orchestrator when the item merges. Migration V035.

**D-716 — The result is a nullable `jsonb` column of the job row, written by the statement that completes the job.** `job.result`
is null until a job succeeds and stays null for a job whose type has no result and for any job that fails. `JobRepository.markDone`
sets `status = 'DONE'`, clears `error` and sets `result` in one `UPDATE`, so a reader never sees a DONE job whose result has not
arrived yet, and a retried or failed attempt never leaves one behind. The handler's own work still commits in its transaction first,
as before; the job row is a separate statement, as `markDone` always was. The table constraint `job_result_shape` keeps the column
honest: a result is a JSON object with a `type` and exists only on a DONE job. Job rows are updatable by design (status, attempts,
lock, error: the worker policies of D-013), so no immutability trigger is added and the existing pattern is followed; the table's
row-level security is unchanged (the same four policies, `FORCE ROW LEVEL SECURITY`), and a result is as invisible to another
tenant as the rest of the row. The column is not in `job_claim_idx` or `job_entity_idx`: nothing queries by result. A job that
finished before V035 has a null result; no backfill, because the numbers were never kept anywhere but the audit entry.

**D-717 — `JobResult` is a sealed interface with one record per job type that has a result.** The first is
`ProposeFactsResult(int proposed, int dropped)` for `PROPOSE_ACADEMIC_FACTS`. Jackson's `@JsonTypeInfo` (property `type`, names by
`@JsonTypeName`) writes and reads it with the application's existing `ObjectMapper`, so the stored column and the API answer are the
same JSON: `{"type":"PROPOSE_ACADEMIC_FACTS","proposed":8,"dropped":0}`. The name is the job type's name, so the discriminator and
`JobView.type` agree; a test pins it. A new job type with a result adds a record to the `permits` list and to `@JsonSubTypes`, and
the compiler then shows every `switch` over results. `GET /jobs/{id}` returns `result` as that object or null (the property is
always present). The audit entry `ACADEMIC_FACTS_PROPOSED` stays the record, with the same two numbers beside the person who asked
(rule 9); the result is for screens. This replaces the mechanism of D-695, not its wording.

**D-718 — `JobHandler.handle` returns `Optional<JobResult>`.** The result has to travel from the handler to the statement that
marks the job done, in the runner. A return value is the only way that is typed, needs no shared state and cannot be forgotten by a
handler that has one (it will not compile without a return). The cost is that the eight other handlers change their signature and
return `Optional.empty()`; the change is mechanical, with no change of behaviour, and it is called out in the pull request because it
touches files of other work items. A side channel (a recorder the handler calls, a thread-local) would have written the result in the handler's transaction, apart from the statement that completes the job (D-716); it was not used.

**D-719 — The Catalog step reads `job.result`, and the sentence of a refusal ends with a full stop.** The poller already reads
`GET /jobs/{id}` every two seconds for the job's status; when the job is DONE it takes the counts from the same answer and no longer
calls `GET /audit`. `CatalogApi.readingCounts` is removed; `readingCounts(job)` in `catalog-model.ts` is a pure function of the job,
unit tested with a result, a result of zero and none. A DONE job without a result (a reading from before V035) still says "Read. What
it found is listed below." as D-695 had it. The 409 sentences of `ProposalApplier` (a fact that differs from the recorded one, a group
that already holds exactly these courses, a course with other credits) now end with a full stop, as the other messages of the product
do; `ProposalApiTest` and `catalog.spec.ts` assert the whole sentence. Tests: the result round-trips through the repository, the
column and the API; a failed job and a job with no result answer null; the CHECK refuses a result on a job that is not DONE, an array
and an object without a type; the job table's policies are exactly the four of D-013 and another tenant finds neither the job nor its
result; the reading's job carries `proposed` and `dropped` equal to the audit entry's; the end-to-end suite reads the same job answer,
checks that the step makes no request to `/api/v1/audit` and that the row's count is the job's.
