## JOB-1 — A job's view carries a typed result; the Catalog step uses it

Branch `job-results`, migration V035, decisions D-716 to D-719 in `docs/decisions/JOB-1.md`. Folded into `PROGRESS.md` by the
orchestrator when the item merges.

## Built

- **Backend** (D-716, D-717, D-718): `job.result jsonb` (V035, with the `job_result_shape` constraint); sealed `JobResult` with
  `ProposeFactsResult(proposed, dropped)`; `JobRepository.markDone(id, result)` completes the job and stores its result in one
  statement; `Job` and `JobController.JobView` carry `result`; `JobHandler.handle` returns `Optional<JobResult>` (the eight other
  handlers return empty); `ProposeFactsHandler` reports the counts it also writes to the audit entry.
- **Conflict sentences** (D-719): the three 409 sentences of `ProposalApplier` end with a full stop.
- **Frontend** (D-719): `JobView` and `JobResult` in `core/models.ts`; `ApiService.jobStatus` returns the whole view;
  `readingCounts(job)` in `catalog-model.ts`; the Catalog step takes the reading's line from the job the poller already read and
  no longer calls `GET /audit`; `CatalogApi.readingCounts` is gone.

## Tests

- `JobRunnerTest`: the result round-trips (repository, column, API with its `type`); a done job without one and a failed job answer
  null; the constraint refuses a result on a job that is not DONE, a non-object and an object without `type`; the job table's four
  policies and `FORCE ROW LEVEL SECURITY` are unchanged and another tenant finds neither the job nor its result.
- `ProposalApiTest`: the reading's job carries 8 proposed and 0 dropped, equal to the audit entry's; the 409 sentence is asserted
  whole, with its full stop.
- `catalog-model.spec.ts`: the line of a reading from a job with a result, with a result of zero and with none.
- `e2e/catalog.spec.ts`: the row's count is the job's result, the step makes no request to `/api/v1/audit`, and the refusal's whole
  sentence.

## Not done

- A job finished before V035 has no result; the Catalog step says only that it was read, as before. No backfill.
- Other job types have no result yet; each adds a record to `JobResult` when a screen needs one.
