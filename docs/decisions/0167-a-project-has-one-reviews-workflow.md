# ADR 0167: A project has one Reviews workflow

**Status:** Proposed
**Date:** 2026-11-27
**Authors:** Felix T.J. Dietrich

**Amends:** [ADR 0085](0085-an-observation-has-one-of-four-outcomes-and-standing-reads-the-newest-decision.md), [ADR 0160](0160-a-sealed-review-hands-off-to-the-mentor.md), [ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md)

**Builds on:** [ADR 0090](0090-a-review-cites-only-captured-bytes-and-admission-verifies-each-citation-once.md), [ADR 0127](0127-every-record-and-route-resolves-to-concrete-readers.md)

**Relates to:** [ADR 0162](0162-a-team-owns-its-growth-record-in-its-workspace.md)

## Context

A repository scan writes the `review` row (`kind = SCAN`, origin `REQUEST` or `SCHEDULE`), and only admins can request, schedule, read and export it.
ADR 0165 decided that a team submits versions of its work for review, but nothing builds that path yet.
A team project would thus get practice feedback in two ways that never meet.
The two ways would differ in who starts a review, who reads it, and how a reader compares two reviews.
The real constraint is that a review's audience is fixed when the review is created. For a team review, the people who may read each observation can also only shrink once it seals. Each read still checks who reads it now.
An admin who configures reviews must not read a team's content because of that role.

## Decision drivers

- The audience of a review follows from it at creation and never changes. Each observation of a team review gets a ceiling of readers when it seals, and the ceiling never widens. Every read checks current membership and sources.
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
   - Planned: the row also gains `sealed_at`, the time of the review's first seal. The seal writes it once, and nothing changes it later, like the audience columns. Decision 3 reads it. One unit adds it, before the first writer of a `TEAM` review:
     1. An expand-only nullable column.
     2. The seal writes it.
     3. A backfill from the earliest `result.recorded_at` of each existing review. It runs before retention can delete those rows (400 days by default). A review whose results are already gone gets its `completed_at`. Nothing reads a ceiling yet, so nothing widens.
     4. The audience guard of decision 3 reads the column.
   - A review created before this decision has no audience. It reads as `OPERATIONAL` if it is a scan or a trial, and as `PERSONAL` if not. No rule gives it a team.
3. **The audience decides the readers, at every read** (ADR 0127).
   - `OPERATIONAL`: the workspace admins and owners, as for a scan or a trial today.
   - `TEAM`: a person reads the content of a `TEAM` review only if both checks pass.
     - The first is fixed at a seal: the person's current membership of the team project began at or before it. This is the content audience ceiling.
       - Each observation, with its evidence, has the ceiling of its own seal (`result.recorded_at`).
       - The review's own content, such as its title, its uncited snapshots and the discussion of the review, has the ceiling of the review's own seal (`review.sealed_at`, decision 2). The time is kept on the review, so the erasure or expiry of a result never changes it.
       - A review that closed with no seal of its own, because all its observations are reused or it has none, uses its close (`review.completed_at`).
       - Until a review has a seal or a close, the read time stands in. That never widens a ceiling, because the seal comes after any earlier read.
     - The second runs at every read: the person is a current member now, and each cited source still allows the read.
     - A member who joins after an observation sealed does not read it, its evidence or the discussion of it. Rejoining counts as joining. So does an account claim: a membership that the claim moves to the claiming account begins at the claim.
     - The discussion of a review follows the review. A member who joined after the review's ceiling reads none of it. This includes entries posted after they joined.
     - A reused observation (decision 5) comes only from a review of the same team. It keeps the seal of the review that sealed it, because no later review seals it again. A member who joined after that seal does not read it, also inside a later review whose own observations they read.
     - A removed member reads nothing.
     - **A review that the person cannot read:** the person's current membership began after the review's ceiling, or a check at read time fails. The comparison rule and the decision rule below use this term.
     - The rule holds for every reader: a direct link, a list or search, evidence and citations, a comparison, the composer and an export. A comparison whose baseline is a review that the person cannot read shows no problem from that baseline. It reads not comparable.
     - A person's own export is the one exception to both membership checks. It holds what a `TEAM` review addressed to the person, and what the person wrote, from every membership, also after they leave or rejoin, because a right of access does not end with a membership. It holds no other content of a team review, and no team-wide content about other members. The source check still applies.
     - Current team decisions (`team_decision`) keep their own reader rule (ADR 0165, update of 2026-11-27, decision 12; #5403): every current member reads them, whatever their join date. A decision shows its own record and its citations. Each reference into a review that the person cannot read shows as unavailable.
     - Current team guidance is a revision. A member reads it only if both of these are true:
       - It was written at or after the start of the member's current membership. After a rejoin, that is the latest join.
       - The member can read each review that it rests on: each sealed at or after that start. A revision that uses an observation rests on the review that sealed it.
     - Otherwise the member sees that team guidance exists, marked unavailable, with no text. The checks at every read apply as well.
     - Decisions and guidance never replay the text, evidence or discussion of a review that the person cannot read.
     - The course owner's answer on what new members see can widen these rules, and only through a change of this ADR.
   - `PERSONAL`: the readers of the person's work, as today.
   - An admin outside the team reads only the aggregate metadata of a `TEAM` review: its status, its coverage, its cost and its total counts. Until the maintainer decides staff visibility (ADR 0165), that admin reads no outcome for each practice.
   - A request for anything more gets the same answer as a review that does not exist. This includes the observations, problems, evidence text, discussion and guidance, and the submitted version with its title and snapshots.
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
   - `setup`: same, or changed. The setup changes when the selector or review digest of a practice changes, or its method. An edit that keeps the review digest, such as new guidance, keeps the setup the same.
   - Two reviews of one commit with different pinned evidence read "Same commit, evidence changed", never "Code changed".
   - A problem is Absent only by today's rule. The practice is comparable, and the baseline's listing was complete. The newer review judged its pair of a changed version from a complete, trusted read with a decided outcome. Neither observation is marked, and the reader may read both. When the newer review did not review a pair, the pair is Not reviewed. Missing coverage is never improvement.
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
- ADR 0165 decision 7: decision 3 names one staff view, the aggregate metadata of a team review for admins.
- ADR 0165, update of 2026-11-27, decision 12: decision 3 adds a per-person ceiling beside the composer's cut at the latest join, and one exception for a person's own export. It also narrows who reads current guidance, including the line on new members under that ADR's open decisions. Current decisions keep their rule.
- ADR 0165 decision 10: a setup can select practices for its item and for the members of the item.

### What this does not decide

- The project page, its routes and its navigation.
- Capacity. One active repository review per workspace stays (ADR 0085 decision 18). The step that serves both kinds of item decides with the production owners how a second request waits.
- New CI or merge-rule connectors. Without one, the CI practice of a repository reads its configuration, and the rest is **Could not determine**.
- Pull requests and issues in the project history, and views across teams.
- How widely Team Mentor is available in stable 1.0.

## Consequences

- Good: one history holds a team's repository and its submitted work. The audience is fixed at creation, and each observation's ceiling of readers when it seals.
- Good: the scan inventory, reuse, budget and SARIF do not change. The comparison keeps its rules, and it gains the evidence side.
- Good: a scheduled and a requested review of one setup are two reviews in one history, each with its origin.
- Bad: `review`, a large table, gets an expand migration now and a contract step later.
- Bad: admins cannot read the content of the team reviews that they configure.
- Bad: a member who joins a team later does not read its earlier reviews, or guidance that rests on them. They still read the current decisions.
- Bad: the cutover of the scheduler needs its own compatibility and rollback proofs.
- Bad: an item-level practice in a scan is new execution.

## Confirmation

Not enforced yet. Each step adds its check:

- The contract: a test serializes a `REQUEST` and a `SCHEDULE` review of a repository commit and of a submitted version into the extended DTOs, and compares them with a JSON fixture.
- The expand migration: a test that an older review reads as `OPERATIONAL` or `PERSONAL`, never `TEAM`.
- The parity proof of #5464: two reviews of one setup on one commit with other CI evidence, a partial review, item-level and member-level coverage, and the readers of a `TEAM` review.
- The request: route tests. The same key returns the same review. The same key with another input is refused. A `requestedBy` in the body never sets the requester.
- The read model: an authority table as tests. It covers each route for a member, a member who joined after an observation sealed, a removed member, an admin outside the team and a guessed id. One synthetic case: A and B are members, and the review of version 1 seals. C joins, and A and B record a current decision. C reads the decision, but not version 1's observations, evidence, discussion, title, uncited snapshots or guidance, through any reader. The review of version 2 seals after C joined and reuses one observation of version 1. C reads version 2's new observations, but not the reused one. A guidance revision written after C joined that rests on version 1 shows to C as unavailable, with no text. So does one that rests on the reused observation. C reads a revision that rests only on reviews sealed after C joined.
- The seal: a test for each audience and origin that the seal records the producer of decision 7.
- The cutover: exactly one scheduled review for each due time, and a rollback.

Until each check exists, a reviewer compares changes to `review`, the scheduler, the scan routes and the review DTOs with decisions 1 to 10.

## Revisit trigger

A reviewed item needs readers that its audience cannot express, or a second writer of scheduled reviews becomes necessary.

## Sources

- [RFC 9110 § 15.5.4](https://www.rfc-editor.org/rfc/rfc9110#section-15.5.4): a server that hides that a forbidden resource exists may answer 404. Decision 3 gives the content of a team review that answer.
- [Stripe, Idempotent requests](https://docs.stripe.com/api/idempotent_requests): a repeated key returns the first result, and a repeated key with other parameters is an error. Decision 1 takes both rules for `requestKey`.
