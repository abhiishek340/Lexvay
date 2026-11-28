# FIX-11 — A source that has never been read is not "Current" (D-661 to D-662)

**D-661 — Health describes what was read, not how long the source has existed.** `SourceHealth.of` no longer falls back
to the source's `createdAt`: HEALTHY needs a successful read (`lastSuccessAt`) within twice the check interval, and a
source with none is STALE, after the checks for BLOCKED, UNREVIEWED, SUSPECT and FAILING (so a source whose first checks
fail still becomes FAILING at the third). `createdAt` is gone from `SourceHealth.Facts` and from the overview's query,
which has no other use for it. The old rule showed a green "Current" beside "Could not fetch" on a new source whose
first check failed, and gave a source nobody ever read two days of being current. The health rule exists once, in Java:
the Sources list and the overview's "Source stale" notice (`jurisdictionsWithUnhealthySource`) both build `Facts` from
the same joins (`CHECK_JOINS`) and call `SourceHealth.of`; no SQL repeats it, so there is nothing to drift.
`SourceHealthApiTest.theOverviewNoticeAgreesWithTheListedHealthOfEachSource` pins that the notice is present for a state
exactly when a source listed there is not HEALTHY. Consequence for the demo: the seeded Colorado source is
`example.invalid` and can never be read, so it shows as not reviewed and, once permitted, as not read yet, and the
overview keeps showing "Source stale" for Colorado. That is truthful: nothing monitors Colorado's rules. Rejected:
treating a never-read source as healthy until its first check is due, which would again say "Current" about a page nobody
has read.

**D-662 — "Not read yet" is a word for STALE with no successful read, not a new health.** The API keeps six healths; the
Sources view (`healthView`) reads STALE with `lastSuccessAt` null as "Not read yet", with the same neutral mark and tone
as "Stale", because a source that was never read is not out of date, there is nothing yet to be out of date. A STALE source
that was read keeps "Stale". `lastSuccessAt` was already on `RuleSourceView`, so no API change was needed. Rejected: a
seventh enum value, which would change the contract and every consumer for what is a presentation of one fact.
