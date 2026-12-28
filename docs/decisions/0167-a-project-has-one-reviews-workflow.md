# ADR 0167: A project has one Reviews workflow

**Status:** Accepted
**Date:** 2026-11-27
**Authors:** Felix T.J. Dietrich
**Accepted by:** the coordinator, on 2026-12-16, after review in [#6612](https://github.com/hephaestus-build/Hephaestus/pull/6612)

**Amends:** [ADR 0085](0085-an-observation-has-one-of-four-outcomes-and-standing-reads-the-newest-decision.md), [ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md), [ADR 0160](0160-a-sealed-review-hands-off-to-the-mentor.md), [ADR 0164](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0164-staff-see-no-private-content-and-support-starts-with-the-person.md), [ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md)

**Amended by:** The [amendment of 2026-12-07](#amendment-of-2026-12-07-only-current-team-members-read-team-reviews) (accepted, Felix 2026-12-07, voice): only current team members read team reviews.
The [amendment of 2026-12-19](#amendment-of-2026-12-19-the-recurring-check-is-the-one-scheduler) (accepted, the coordinator): the recurring check is the one scheduler, and a review setup is a team's choice of practices.

**Builds on:** [ADR 0090](0090-a-review-cites-only-captured-bytes-and-admission-verifies-each-citation-once.md), [ADR 0127](0127-every-record-and-route-resolves-to-concrete-readers.md)

**Relates to:** [ADR 0162](0162-a-team-owns-its-growth-record-in-its-workspace.md)

## Context

A repository scan writes the `review` row (`kind = SCAN`, origin `REQUEST` or `SCHEDULE`), and only admins can request, schedule, read and export it.
ADR 0165 decided that a team submits versions of its work for review, but nothing builds that path yet.
A team project would thus get practice feedback in two ways that never meet.
The two ways would differ in who starts a review, who reads it, and how a reader compares two reviews.
The real constraint is that a review's audience is fixed when the review is created. Each read still checks who reads it now.
Course staff support a team, so they read its work and feedback. Students are told this when the course starts.

## Decision drivers

- The audience of a review follows from it at creation and never changes. Every read checks current membership and sources.
- One request, one record and one read model for every reviewed item.
- A failed read never becomes a result, and missing coverage never reads as improvement.
- No history moves: an existing review keeps its id and its meaning.
- The production review capacity is shared, and this decision does not increase its load.

## Considered options

1. **Keep scans as an admin product, and add team reviews beside them.** Two request paths, two histories and two comparison rules must agree. A team cannot review its repository.
2. **One navigation item over the two workflows.** It looks like one workflow, but each half keeps its own record, readers and comparison. Missing coverage then reads differently on each side.
3. **One request, one record and one read model, with an audience fixed at creation (chosen).** The scan inventory, reuse, budget, comparison and SARIF stay capabilities of a review of a repository. This costs an expand migration, a repository mapping and a cutover of the scheduler.

## Decision

1. **One request.** Each review that a review setup starts enters one server command: `SetupReviewRequest(workspaceId, setupId, item, origin, requestKey, requestedBy)`. The existing `ReviewRequest` of the review module stays the internal request for every review.
   - `item` is the reviewed item at a version: a submitted version (`SubmittedVersion(versionId)`) or a repository at a commit (`RepositoryCommit(repositoryItemId, ref, commit)`).
   - Without a `commit`, the server pins the head of the monitored default branch at creation. With a `commit`, the server refuses a commit that is not that head.
   - `origin` is `REQUEST` or `SCHEDULE`. The HTTP route takes only `REQUEST`. Only the review scheduler writes `SCHEDULE`.
   - The server sets `requestedBy` from the signed-in account. It is never a body field. A `SCHEDULE` review has no requester.
   - The same `requestKey` returns the same review. The server refuses the same key with another input. The scheduler derives its key from the setup and the due time, so one due time gives one review.
   - The request has no audience and no budget. Both come from the setup.
   - A pull request or an issue at a revision keeps its own review, and it does not enter this request in 1.0. An event, a member's request, a recurring check or a backfill starts it (ADR 0085 decision 6). A trial is an admin's try of one practice (ADR 0118).
2. **One record.** The existing `review` row gains `setup_id`, `version_kind`, `audience` and `audience_team_id`.
   - `version_kind` is `REPOSITORY_COMMIT`, `SUBMITTED_VERSION` or `ITEM_REVISION`.
   - `audience` is `OPERATIONAL`, `TEAM` or `PERSONAL`. `audience_team_id` is set only when the audience is `TEAM`.
   - The server writes `version_kind` and `audience` for every new review, and `setup_id` when a setup starts it. Nothing changes them later.
   - The row also has `sealed_at`, the time of the review's first seal (#5630). The seal writes it once, and nothing changes it later, like the audience columns. Since 2026-11-30, no reader rule reads it. #5630 added it:
     1. An expand-only nullable column.
     2. The seal writes it.
     3. A backfill from the earliest `result.recorded_at` of each existing review. It runs before retention can delete those rows (400 days by default). A review whose results are already gone gets its `completed_at`.
   - A review created before this decision got its audience from a backfill: `OPERATIONAL` if it is a scan or a trial, and `PERSONAL` if not. No rule gives it a team. Every review now stores its audience and its kind of version.
3. **The audience decides the readers, at every read** (ADR 0127).
   - `OPERATIONAL`: the workspace admins and owners, as for a scan or a trial today.
   - `TEAM`: a person reads the content of a `TEAM` review only if both checks pass at the read:
     - The person is a current member of the team project now, or a workspace admin or owner (staff).
     - Each cited source still allows the read.
     - A member who joins later reads the team's full history: each review, its observations and evidence, the discussion, the decisions and the guidance, as in any shared team tool. Joining says so.
     - A removed member who is not staff reads nothing.
     - **A review that the person cannot read:** a check at read time fails. The comparison rule and the decision rule below use this term.
     - The rule holds for every reader: a direct link, a list or search, evidence and citations, a comparison, the composer and an export. A comparison whose baseline is a review that the person cannot read shows no problem from that baseline. It reads not comparable.
     - A person's own export is the one exception to the membership check. It holds what a `TEAM` review addressed to the person, and what the person wrote, from every membership, also after they leave or rejoin, because a right of access does not end with a membership. It holds no other content of a team review, and no team-wide content about other members. The source check still applies.
     - Every current member reads the current team decisions (`team_decision`, ADR 0165, update of 2026-11-27, decision 12; #5403). A decision shows its own record and its citations. Each reference into a review that the person cannot read shows as unavailable.
     - Every current member reads the current team guidance, unless it rests on a review that the person cannot read. A revision that uses an observation rests on the review that sealed it. The member then sees that team guidance exists, marked unavailable, with no text.
     - Decisions and guidance never replay the text, evidence or discussion of a review that the person cannot read.
     - The rules for new members and for staff are the maintainer's defaults of 2026-11-30, until the course owner answers. A stricter answer changes this ADR.
   - `PERSONAL`: the readers of the person's work, as today.
   - Staff read a team's versions, reviews, feedback, decisions and the messages of its review discussions, as a member does. That is team space, and staff are there to support the team. A team's space is not a person's private content. A person's private conversations keep the rule of ADR 0164: the personal mentor and Ask privately.
   - Anyone else gets the same answer as for a review that does not exist. This includes the observations, problems, evidence text, discussion and guidance, and the submitted version with its title and snapshots.
   - An export holds only what its reader may read, except the person's own export of what was addressed to them or written by them (above).
   - A `TEAM` review of a repository needs an admin to map the repository to the team project first (`project_team_repository`). When the mapping is removed, later reviews cannot be `TEAM` reviews. No earlier review changes.
4. **One read model.** The history, detail and comparison of each review that a setup starts extend `ReviewSummaryDTO` and `ReviewDetailDTO`. The schedule of a setup extends `ReviewScheduleDTO`. No second DTO family exists for an audience or for a kind of item. A contract test with a JSON fixture holds the field shapes. Until the cutover, the scan routes and their DTOs (`ScanSummaryDTO`, `ScanDetailDTO` and the scan report) stay as today's operational view. The DTOs of a person's reviews and of trials stay as they are.
5. **Coverage counts the planned pairs of each practice as reviewed, withheld or not reviewed, for each level.** A reused pair counts as reviewed, and the reused count is a part of the reviewed count.
   - A practice reviews at one level: the item itself (the repository at its commit, or the submitted version), or each listed member of the item (a file of the repository). A setup for a repository can select practices of both levels. An item-level practice reviews the repository item at the commit, with the evidence pinned for it.
   - Member observations never add up to an observation about the item.
   - A review that closes with a planned pair not reviewed is Partial. It shows its coverage, and it never reads as complete.
   - The server pins evidence from outside the commit once, when it creates the review, and records when it read it. Examples are CI runs and a merge-rule snapshot.
   - A required source that the server cannot read withholds its practice, with no observation (ADR 0085 decision 9, ADR 0165 decision 6). Evidence that no source holds, such as a merge rule when no connector reads one, leaves its criteria **Could not determine**. An incomplete source never proves that something is absent.
6. **A comparison keeps today's rules and names three independent changes.** Its baseline is the newest earlier closed review of the same setup, item and branch.
   - `version`: same, or changed (another commit, or another submitted version).
   - `evidence`: same, changed or unknown.
   - `setup`: same, or changed. The setup changes when the selector or review digest of a practice changes, or its method. An edit that keeps the review digest, such as a new guide image, keeps the setup the same.
   - Two reviews of one commit with different pinned evidence read "Same commit, evidence changed", never "Code changed".
   - A problem is Absent only by today's rule. The practice is comparable, and the baseline's listing was complete. The newer review judged its pair of a changed version from a complete, trusted read with a decided outcome. Neither observation is marked, and the reader may read both. When the newer review did not review a pair, the pair is Not reviewed. Missing coverage is never improvement.
   - For an item review, **No longer present** needs proof that the cited text is gone from the changed work. This does not prove a repair. If the check also changed, the comparison says **Work and check changed** and gives no credit.
7. **At seal, the audience chooses one producer** (ADR 0160 decision 1).
   - `OPERATIONAL`: `OBSERVATIONS`. No composer runs, and no feedback goes out. The report is its view.
   - `TEAM`: `TEAM` for a `REQUEST` review when the conditions of ADR 0165 hold, and `OBSERVATIONS` otherwise. A `SCHEDULE` review never composes.
   - `PERSONAL`: the producers of ADR 0160 decision 1, as today.
8. **No history moves.** An existing scan keeps its id, report, comparison, SARIF and retention as an `OPERATIONAL` review. No old review gets team readers, a discussion or team memory.
9. **One writer of scheduled reviews.** The review scheduler is the only writer of `SCHEDULE` reviews, and the scan driver only advances reviews. Until the cutover, the recurring check opens scans as it does now, and no setup schedules a repository.
10. **One item key.** A review and its results key on `item`, for every kind of version.
    - A team's submitted work has one `item` row for each `team_item`. Its kind is the team item's kind, such as `team.board`, and its source is the `team_item`. The row is written with the `team_item` and removed with it.
    - A review of a submitted version names that `item` and pins the `team_item_version` as its version. All versions of one team item form one history, and decision 6 chooses the baseline in it.
    - No second item key exists on `review` or on `result`.

### What this changes in other ADRs

- ADR 0085 decision 6: a review also records its setup, its kind of version and its audience when it is created.
- ADR 0085 decision 18: a scan that a setup starts can hold item-level practices beside its file practices. One active scan for each workspace stays.
- ADR 0160: decision 1 gains the producer choice by audience of decision 7.
- ADR 0165 decision 4: it no longer names a pinned repository commit as a route to a submitted version. A repository at a commit is its own kind of version.
- ADR 0165 decision 3: receiving-team authority also lets the staff role read.
- ADR 0165 decision 7: decision 3 names the staff view: staff read what a member reads of the team.
- [ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md) decisions 1, 3 and 4: staff read a team's space (decision 3). It is the team's space, not a per-person path. It is one more staff view that lists a team's observations, beside approvals and corrections. It does not expire. Decision 4's sweep of staff routes excludes the team routes of decision 3. A team observation is about the team's work and names no person.
- [ADR 0164](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0164-staff-see-no-private-content-and-support-starts-with-the-person.md) decision 8 and its decision drivers: staff also read the words of a team's members, and Hephaestus's words to the team, in that team's space (decision 3). The team routes of decision 3 are a second exception to `StaffRoutesReturnNoPrivateContentTest`, beside the support share read. A person's private conversations keep that ADR's rule.
- ADR 0165, update of 2026-11-27, decision 12: decision 3 adds one exception for a person's own export. Since 2026-11-30, a new member reads the full history, and the composer has no cut at the latest join.
- ADR 0165 decision 10: a setup can select practices for its item and for the members of the item.

### What this does not decide

- The project page, its routes and its navigation.
- Capacity. One active repository review per workspace stays (ADR 0085 decision 18). The step that serves both kinds of item decides with the production owners how a second request waits.
- New CI or merge-rule connectors. Without one, the CI practice of a repository reads its configuration, and the rest is **Could not determine**.
- Pull requests and issues in the project history, and views across teams.
- How widely Team Mentor is available in stable 1.0.

## Consequences

- Good: one history holds a team's repository and its submitted work. The audience is fixed at creation.
- Good: the scan inventory, reuse, budget and SARIF do not change. The comparison keeps its rules, and it gains the evidence side.
- Good: a scheduled and a requested review of one setup are two reviews in one history, each with its origin.
- Bad: `review`, a large table, gets an expand migration now and a contract step later.
- Bad: a member who joins a team later reads what the team did before they joined, so joining must say so.
- Bad: the cutover of the scheduler needs its own compatibility and rollback proofs.
- Bad: an item-level practice in a scan is new execution.

## Confirmation

These checks exist:

- `ReviewsContractTest`: the contract of decision 4, as a JSON fixture.
- `ReviewAudienceStorageIntegrationTest`: the audience and the kind of version of decision 2.
- `ContentAudienceGuardIntegrationTest`, `BoardAudienceIntegrationTest` and `BoardAudienceReadersArchTest`: the current-member rule of decision 3 for the content of a `TEAM` review. They do not check that each cited source still allows the read.
- `TeamReviewRequestIntegrationTest` and `SetupReviewRequestsIntegrationTest`: the request of decision 1.
- `TeamReviewFeedbackReadersIntegrationTest`: the counts by location and by reason of the [update of 2026-12-15](#update--2026-12-15-counts-by-location-and-by-reason).

The list below is the plan from when this ADR was proposed. Where no check above covers an item, a reviewer compares changes to `review`, the scheduler, the scan routes and the review DTOs with decisions 1 to 10.

- The contract: a test serializes a `REQUEST` and a `SCHEDULE` review of a repository commit and of a submitted version into the extended DTOs, and compares them with a JSON fixture.
- The migration: a test that each review from before the audience columns gets `OPERATIONAL` or `PERSONAL`, never `TEAM`, and that every review then names its audience and kind of version.
- The parity proof of #5464: two reviews of one setup on one commit with other CI evidence, a partial review, item-level and member-level coverage, and the readers of a `TEAM` review.
- The request: route tests. The same key returns the same review. The same key with another input is refused. A `requestedBy` in the body never sets the requester.
- The read model: an authority table as tests. It covers each route for a member, a member who joined after an observation sealed, a removed member, staff, a non-member and a guessed id. One synthetic case: A and B are members, and the review of version 1 seals. C joins. C reads version 1's observations, evidence, discussion, title and guidance, and the current decisions, as A does. C leaves and gets the same answer as for a random id on each of those reads. A workspace admin outside the team reads them as A does. A version that is withdrawn reads as unavailable to every member.
- The guard: no read compares a join time with a seal. The ceiling code of #5630 is removed.
- The seal: a test for each audience and origin that the seal records the producer of decision 7.
- The cutover: exactly one scheduled review for each due time, and a rollback.

## Revisit trigger

A reviewed item needs readers that its audience cannot express, a second writer of scheduled reviews becomes necessary, or the course owner answers what new members and staff of a team see.

## Sources

- [RFC 9110 § 15.5.4](https://www.rfc-editor.org/rfc/rfc9110#section-15.5.4): a server that hides that a forbidden resource exists may answer 404. Decision 3 gives the content of a team review that answer.
- [Stripe, Idempotent requests](https://docs.stripe.com/api/idempotent_requests): a repeated key returns the first result, and a repeated key with other parameters is an error. Decision 1 takes both rules for `requestKey`.

## Amendment of 2026-12-07: only current team members read team reviews

**Status of this amendment:** Accepted (Felix, 2026-12-07, voice). The rest of this ADR stayed proposed until 2026-12-16.

- **Decision 3, `TEAM` audience.** A person reads the content of a `TEAM` review only if both checks pass at the read:
  - The person is a current member of the team project now.
  - Each cited source still allows the read.
- **Coaches and admins who belong to the team.** A coach who belongs to the team is a member and reads as a member.
  A workspace admin who is a member also reads as a member.
  To give a coach access, add the coach to the team.
- **A workspace admin outside the team reads no team content.**
  - The admin sees the setup and the run status of the team's reviews: states, counts and stop reasons.
  - Exact times in that status follow [ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md) decision 14 on linkable fields.
  - For team content, that admin gets the same answer as for a review that does not exist.
- **No join-date cutoff.** A current member reads the team's full history, as decision 3 says.
  No read compares the date of a join with a review, a seal, a decision or guidance.
  No separate flow shares older history with a new member.
- **Audit.** The existing audit of team membership applies. It records each admin action that creates a team or changes its members.
- **Who can change membership** is a separate question. This amendment adds no notification and no limit on who can join.
- **This replaces these clauses:**
  - In decision 3: "or a workspace admin or owner (staff)", the staff bullet, and the sentence that the rules for new members and for staff are defaults. "A removed member who is not staff reads nothing" now reads "A removed member reads nothing".
  - In § Context: the sentence that course staff read a team's work and feedback.
  - In § What this changes in other ADRs: the bullets that give staff a read of the team's space. They are the bullets on ADR 0165 decisions 3 and 7, ADR 0125 decisions 1, 3 and 4, and ADR 0164 decision 8. ADR 0125 gains no team staff view, and ADR 0164 gains no exception for team routes.
  - In § Confirmation: the read-model lines on staff. A workspace admin outside the team gets the same answer as for a random id on each read of team content.
  - In § Revisit trigger: what staff of a team see is decided.
- **ADR 0165** records the same rule in its [amendment of 2026-12-07](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md#amendment-of-2026-12-07-only-current-team-members-read-team-work).

**Confirmation of this amendment:** route and database tests for three actors: a member, an admin who is a member, and an admin outside the team.

- An admin outside the team gets the refusal for an unknown review on every read of team content. This includes the review detail, results, evidence, discussion, decisions and guidance.
- That admin still reads the setup and the run status of the team's reviews, with no content.
- An admin who is a member reads exactly what a member reads.
- A member who joins after a review sealed reads that review, as a member who joined earlier does.
- A removed member reads nothing.

## Update — 2026-12-12: practice review figures

The [December 7 amendment](#amendment-of-2026-12-07-only-current-team-members-read-team-reviews), implemented in [#6245](https://github.com/hephaestus-build/Hephaestus/pull/6245), limits an administrator outside the team to setup and operational status.
The [practice review figures rule](0125-hephaestus-is-never-a-performance-instrument.md#update--2026-12-12-practice-review-figures) applies the floor to each response and keeps these limits when a reader compares responses.
A withheld part can also withhold the total that the API names for that part.
The same review access rule applies when a reader compares rows in one response, including practices that share reviews and a count alongside the exact live `waitingLong`.
Each review that contributes to an outcome, feedback or timing figure is one that the same reader can open with content.

- A review shows its content when the reader has access to its audience and the review's version has not ended. [`TeamReaders.shows`](https://github.com/hephaestus-build/Hephaestus/blob/main/server/application/src/main/java/de/tum/cit/aet/hephaestus/reviews/review/TeamReaders.java#L41-L43)
- The outcome, feedback, and marked incorrect queries apply the team and ended-review filters. [`ReviewOverviewRepository`](https://github.com/hephaestus-build/Hephaestus/blob/main/server/application/src/main/java/de/tum/cit/aet/hephaestus/reviews/review/ReviewOverviewRepository.java)
- The timing query leaves out hidden reviews, and the timing service leaves out ended reviews. [`ReviewTimingRepository`](https://github.com/hephaestus-build/Hephaestus/blob/main/server/application/src/main/java/de/tum/cit/aet/hephaestus/reviews/review/ReviewTimingRepository.java) and [`ReviewTimingFactsQueryService.window`](https://github.com/hephaestus-build/Hephaestus/blob/main/server/application/src/main/java/de/tum/cit/aet/hephaestus/reviews/review/ReviewTimingFactsQueryService.java)
- `waitingLong` is operational status. A `HIDDEN` review already shows its operational status. [`ReviewContentState`](https://github.com/hephaestus-build/Hephaestus/blob/main/server/application/src/main/java/de/tum/cit/aet/hephaestus/reviews/review/dto/ReviewContentState.java)

## Update — 2026-12-15: counts by location and by reason

The counts of feedback by location (`/practices/reviews/feedback/locations`) and by reason (`/practices/reviews/feedback/reasons`) stay exact, also for fewer than 5 reviews.
The [practice review figures rule](0125-hephaestus-is-never-a-performance-instrument.md#update--2026-12-12-practice-review-figures) does not withhold them.

- Each count groups the rows of the feedback list, with the same filter and for the same reader. The list total with that filter gives the same number. [`FeedbackQueryRepository.counts`](https://github.com/hephaestus-build/Hephaestus/blob/main/server/application/src/main/java/de/tum/cit/aet/hephaestus/mentor/feedback/FeedbackQueryRepository.java)
- A floor on these counts would thus hide nothing from the reader.
- In the API, an exact count can stand beside an overview total that the floor withholds. The overview page then shows **Not shown** in place of the rows of that total.
- If the list stops showing a row to a reader, these counts must also leave it out, or get the floor.

**Confirmation:** `TeamReviewFeedbackReadersIntegrationTest` checks that each count by location and by reason equals the list total with the same filter. It checks this for a workspace owner outside the team and again after the owner joins the team.

## Update — 2026-12-18: team mentoring off

While team mentoring is off in a workspace, no person reads the content of a `TEAM` review.
This includes current members and staff.
Decision 3 then gives every reader the answer for a review that does not exist.
Nothing is deleted. When team mentoring is on again, each reader reads as before.

- The content audience guard holds this rule, beside the current-member check. [`ContentAudienceGuardAdapter`](https://github.com/hephaestus-build/Hephaestus/blob/main/server/application/src/main/java/de/tum/cit/aet/hephaestus/reviews/adapter/ContentAudienceGuardAdapter.java)
- The person's own export of decision 3 does not read the guard. It still holds what a `TEAM` review addressed to the person, and what the person wrote.
- The guard answers one question without the setting: whether a person is in the audience of their own words. Outside the guard, which adds the setting to it for every read, only the withdrawal of the person's own question asks it. That answer reads no content.
- A member's own conversation stays readable, as their export does.

**Confirmation:** `TeamContentCanarySweepIntegrationTest` reads every GET route as five readers with team mentoring on, off and on again. While off, no route serves the team's content, except a member's own data. Each route answers a team member as it answers a reader of the same role outside the team. `BoardAudienceReadersArchTest` checks that only the withdrawal asks the audience of a person's own words.

## Update — 2026-12-22: personal observations leave the practice review figures

Staff do not read the observations of a `PERSONAL` review ([ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md#amendment-of-2026-12-06-ordinary-roles-validate-and-staff-reads-follow-decision-3), amendment of 2026-12-06, item 5).
The [practice review figures update](#update--2026-12-12-practice-review-figures) permits overlapping windows because the reader can open each review that contributes.
For the outcome of a personal review, that reason no longer holds.
Two windows that differ by one personal review would show its outcome.

- The observation, marked incorrect and practice figures of the overview count only observations that the same reader can open. [`ReviewOverviewRepository`](https://github.com/hephaestus-build/Hephaestus/blob/main/server/application/src/main/java/de/tum/cit/aet/hephaestus/reviews/review/ReviewOverviewRepository.java) applies `BoardAudience.STAFF_RESULT`.
- A practice row also leaves out feedback that rests on a personal observation, because that observation gives the feedback its practice.
- Personal reviews still count in the review statuses, the feedback totals and the timing. The reader can open each of these reviews and pieces of feedback, and sees the same status and times there.
- If a later change hides feedback or times of a personal review from staff, the same change takes them out of these figures.
- A workspace with only personal reviews shows no observations and no practice rows in its overview.
- We declined to keep these outcomes for fixed periods that never overlap (decision 14 of ADR 0125). The 2026-12-12 update of ADR 0125 already declined a form of it, and adopting it needs a new decision.

**Confirmation:** `ReviewFiguresFloorIntegrationTest.shouldKeepAPersonalObservationOutOfEveryFigureThatCouldGiveItsOutcomeAway`.

## Amendment of 2026-12-19: the recurring check is the one scheduler

**Status of this amendment:** Accepted (the coordinator, 2026-12-19).

No production code ever created a review setup for a repository outside a team, so the scheduler of setups had nothing to start.
The recurring check already schedules pull requests, issues and repositories.
A move of repositories to setups would keep two schedulers.
It would also put their new observations in another setup lineage, and the last scan's problems would stay open beside the new ones.

- **Decision 9: one scheduler.** The recurring check is the only writer of `SCHEDULE` reviews. No setup schedules a review.
  The setup scheduler and its setting are deleted. No schedule moves, so no cutover and no rollback proof is necessary.
- **Decision 1: a setup is a team's choice of practices.** A person starts each review of a setup, so `SetupReviewRequest` has no `origin`, and its requester is required.
  An `OPERATIONAL` review of a repository needs no setup. An admin or the recurring check starts it with a `ReviewRequest`.
  Its practices, its budget and its history are those of today's scans.
- **Decision 4: the scan routes go.** The report of a repository review, its files, its problems and its SARIF are parts of the review that `ReviewDetailDTO` shows.
  They move to the routes of reviews. `ScanSummaryDTO` and `ScanDetailDTO` are deleted.
- **Decision 5: a practice of the repository needs no setup.** It runs in each review of a repository, beside the practices of the files.
- **Decision 6: a comparison names two changes.** They are the version and the setup. Nothing pins evidence from outside the commit, so the evidence was always unknown.
  The comparison can name it again when a source pins it.

**What replaces what.** These clauses no longer apply:

- In decision 1: the `SCHEDULE` origin of a setup's review, and the key that the scheduler derives from a setup and a due time.
- In decision 4: "The schedule of a setup extends `ReviewScheduleDTO`", and the sentence that keeps the scan routes until the cutover.
- In § Consequences: the line on a scheduled and a requested review of one setup, and the line on the proofs of the cutover.
- In § Confirmation: the proof of the cutover, and "of one setup" and "with other CI evidence" in the parity proof. A repository review outside a team has no setup, and no source pins evidence from outside the commit.

**Order of the work.** The first change deletes the setup scheduler. The second builds decisions 4, 5 and 6 as this amendment states them.
The last change of [#5464](https://github.com/hephaestus-build/Hephaestus/issues/5464) lets a team request the review of its repository from its project page.

**Confirmation of this amendment:** `RepositoryReviewHistoryIntegrationTest`.
The recurring check and a request review one commit. Both judge it alike and share one history.
When the budget ends one review early, the next review starts with the files that it did not reach.
The same test reads a `TEAM` review of a repository as a member, as an admin outside the team and as a member of no team.

## Amendment of 2026-12-27: a corrected check changes the setup

**Status of this amendment:** Accepted (the coordinator, 2026-12-27).

An admin can publish a corrected check that expects the same as before ([ADR 0118, amendment of 2026-12-27](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md#amendment-of-2026-12-27-an-admin-saves-publishes-and-uses-a-version)).
This makes decision 6 more exact:

- **Problems** are compared when both versions of the practice have the same meaning key.
- **`setup`** reads changed when the version and the review digest of a practice both differ, also if its problems are compared.
  The digest alone does not count: an upgrade can give the digest of a stored version another form.
- A change of the workflow package alone does not show in `setup` yet. Reviews do not run packages yet.

`FrozenScanReportTest#shouldSayThatTheSetupChangedWhenACheckWasCorrected` checks the second rule.

## Update — 2026-12-23: a migration test goes with the upgrade floor

`ReviewAudienceRequiredMigrationTest` was removed with the upgrade floor of 1.0.0-rc.31.
It covered only reviews from before the audience columns. No other decision or confirmation changes.

## Update — 2026-12-27: a scan matches problems across model methods

This update changes decision 6 for a practice whose method changed and whose standard did not.
When the listing of the baseline was complete, its problems are matched with those of the baseline: New, Unchanged or Updated.
Before, each one was New.
None is Absent, because a scan does not check that the quoted text is gone.
The practice still reads Method changed, and the setup still reads changed.
The SARIF export still gives no baseline for such a review. The report of a closed review does not change.

**Confirmation:** `SetupReviewChangeIntegrationTest#shouldMatchProblemsAcrossModelsAndReadNoneAsAbsent`.

## Update — 2026-12-27: no team questions, decisions or guidance

Hephaestus no longer stores or shows the questions, decisions or guidance of a team ([#7601](https://github.com/hephaestus-build/Hephaestus/issues/7601)).
Decision 3 no longer applies to them. It still decides who reads a team review, its results and the feedback in its discussion.
The person's own export holds no message of a team discussion, because only Hephaestus writes there.

**Confirmation:** `TeamDiscussionIntegrationTest` and `TeamQuestionsRemovalMigrationTest`.

## Update — 2026-12-28: no team projects

Team projects are removed ([#7602](https://github.com/hephaestus-build/Hephaestus/issues/7602)), so no review has a team audience, and no review setup exists.
The rules above for operational reviews and repository reviews hold.
A board review has its own rules in [ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md#amendment-of-2026-12-28-team-projects-are-removed-and-a-board-has-one-audience).
