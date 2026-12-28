# ADR 0165: A team reviews immutable submitted versions within its own scope

**Status:** Proposed
**Date:** 2026-11-27
**Authors:** Felix T.J. Dietrich

**Amends:** [ADR 0095](0095-one-adapter-for-each-provider-behind-a-vendor-neutral-spi.md), [ADR 0160](0160-a-sealed-review-hands-off-to-the-mentor.md)

**Amended by:** [ADR 0167](0167-a-project-has-one-reviews-workflow.md) (one Reviews workflow), [ADR 0185](0185-hephaestus-reads-a-figma-version-with-the-members-own-grant-at-the-members-request.md) (the Figma link import). The [amendment of 2026-12-02](#amendment-of-2026-12-02-a-private-answer-from-team-evidence) (accepted, Felix 2026-12-02): when a private answer from team evidence is deleted.
The [amendment of 2026-12-07](#amendment-of-2026-12-07-only-current-team-members-read-team-work) (accepted, Felix 2026-12-07, voice): only current team members read team work.
The [amendment of 2026-12-24](#amendment-of-2026-12-24-a-member-reviews-their-own-captured-work) (proposed): a member asks for a private review without a team project.
The [amendment of 2026-12-28](#amendment-of-2026-12-28-team-projects-are-removed-and-a-board-has-one-audience) (accepted): team projects are removed, and a board has one audience.

**Builds on:** [ADR 0090](0090-a-review-cites-only-captured-bytes-and-admission-verifies-each-citation-once.md), [ADR 0099](0099-aggregates-own-their-lifecycle-and-module-boundaries.md), [ADR 0127](0127-every-record-and-route-resolves-to-concrete-readers.md)

**Relates to:** [ADR 0162](0162-a-team-owns-its-growth-record-in-its-workspace.md), [ADR 0163](0163-the-mentor-builds-a-context-packet-from-current-source-refs.md), [ADR 0157](0157-the-mentor-core-keeps-what-the-person-saves-and-each-answer-shows-what-it-used.md)

## Context

A team wants formative feedback on work in progress that lives outside a repository, for example a board, a design or a model.
People change the source while they work on it.
The server often cannot read it, and several tools produce such work.
An observation is useful only when the team can open exactly what it was about, also after the source changed.
Practice Review already measures a pinned version of an item and verifies each citation against captured bytes.

## Decision drivers

- Never turn a capture failure or an unverifiable criterion into a claim about work.
- A team's work reaches only that team's current members and the workspace's staff (ADR 0167 decision 3).
- Every claim opens the exact evidence it rests on.
- One review path for every tool.
- No connector platform before two adapters show what they share.

## Considered options

1. **Review the live source.** The server reads the tool when it reviews. Each person must grant lasting provider access. Evidence changes under the observation. Tools with no server API stay out.
2. **A separate reviewer in each tool.** Each host then has its own records, authority checks and feedback.
3. **Treat an upload as a file in a created repository.** It invents commits, authors and access that do not exist.
4. **Teams submit immutable versions to one contract (chosen).** Practice Review measures them. Hephaestus stores the submitted work, and it owns the retention and erasure of that work.

## Decision

1. **The submitted version is the reviewed thing.** The reviewed item has a kind that names its shape. A practice runs only on its own kind. The item belongs to one team project in one workspace. The workspace is the access and budget boundary. The team project is the people and their work. Each version is immutable and holds one or more snapshots. A change is a new version. Neither the item nor a version has a draft state.
2. **Snapshot, source revision and live link are three things.**
   - A snapshot is what the sender saw and then submitted. It is the evidence.
   - The server records a source revision only when it read the source with the submitting member's own access.
   - A live link is a pointer. A review never fetches it, and it is never evidence.
3. **The server checks two authorities.** Source authority says what the member could supply. Either the member supplied the bytes, or the server read them as that member. Receiving-team authority is current team membership. For a read, the staff role also passes (ADR 0167 decision 3). The server checks it at submit, request, capture, admission, delivery and every read. A host identity or a share link grants neither.
4. **Every entry route uses this contract.** The routes are a capture inside a tool and an authenticated link import. They are also an explicit upload and a pinned repository commit. A host starts a review and shows an authorized view of the same record. It keeps no second review.
5. **The server derives every anchor.** An anchor names a version, a snapshot and an element of it. The server derives the element from verified cited text. An observation can cite several anchors. The server verifies each citation on its own. Each citation stays within one element. An anchor resolves only in its own version. Nothing matches elements across versions.
6. **Missing evidence stays missing.** The version records what the capture left out. A practice that cannot read a required source as it declares is withheld with that reason. It records no observation (ADR 0090 decision 6). A claim that something is absent needs that source captured whole. A criterion can need evidence that no source holds. It then ends as **Could not determine**. No gap ends as **Not met**. A claim about visual qualities needs verified visual evidence. Until such evidence exists, the review says that it cannot verify visual criteria.
7. **Team observations belong to the team.** They create no person's observation, standing or score (ADR 0162 decision 4, ADR 0125). They reach no practice page and no shared source. They reach no staff view unless this ADR or a later one names it. `Readers` gains a project team kind (ADR 0127).
8. **Members ask questions in their own conversations.** A team review shows results only.
9. **Every store has its reverse.** Withdrawal of a version deletes its content. Deletion and erasure paths ship before the first write.
10. **A named review setup chooses what Practice Review measures.** It selects existing practices of one item kind. It names required and optional evidence slots, and the team projects that can use it. A review keeps a copy of its setup. A request through a setup reviews only the setup's practices that Hephaestus reviews at that time. A practice that an admin stopped stays in the setup. The compiled definitions and the captured sources decide eligibility. No adapter selects practices, and no model guesses a kind. A rationale never satisfies evidence about the work.
11. **The seal chooses the presentation once.** Nothing reads it again as a choice. `OBSERVATIONS` shows the sealed observations and their next steps, labeled as observations. No composer runs.
12. **A team composition is a later extension of ADR 0160, not a change of it.** The seal chooses the `TEAM` producer once, only for a requested review. The composer runs on the mentor runtime after that runtime's release path is safe. Practice Review owns applicability, coverage, observations and the seal. The composer orders and words guidance about sealed problems, or says nothing. It creates no evidence and changes no result. It reads only this item's sealed rows, its previous review and the team's decisions. It never reads a personal record. It has its own audience check at composition, commit and render. It has its own erasure and withdrawal basis. It sends nothing proactively. The owner-only rules of ADR 0160 do not change.
13. **Each invariant has one owning module in the one deployment.**

    | Context               | Module                                                  | Owns                                                                                                        | Never owns                                          |
    | --------------------- | ------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------- | --------------------------------------------------- |
    | Capture               | `integration.submission`, and one package for each tool | the typed immutable version, its elements and anchors, normalization, the source authority check            | practices, applicability, observations, team policy |
    | Practice Review       | `practices`, with runs hosted by `agent`                | practice versions, review setups, applicability, execution, sealed observations, coverage, the presentation | tool types, membership                              |
    | Project               | `project`                                               | teams, membership, the receiving-team authority                                                             | capture, observations                               |
    | Mentor                | `mentor`                                                | composition over sealed observations under the permitted scope, or silence                                  | evidence, observations, membership                  |
    | Hosts and the web app |                                                         | the same authorized read                                                                                    | state of their own                                  |

    - Modules meet through named interfaces and ports. Practice Review reaches work and its audience only through neutral ports in `integration.core`. It depends on no tool package and not on `project`. Tool types stay inside their capture package.
    - This amends ADR 0095 decision 1. `integration` also holds `submission` and one package for each capture tool. These packages have no provider connection.
    - The pull request that adds the first one also adds it to the layout test and the import guards. It also records the change in ADR 0095.
    - No new service and no plugin framework.

### What this does not decide

- Team growth records, commitments, check-ins and proactive mentoring stay in ADR 0162.
- Until decision 12 ships, a review of a team item takes no producer of ADR 0160. It writes no mailbox event, work comment, advice or contact. ADR 0160 keeps governing reviews about a person.
- The mentor runtime's own decision defines the runtime shapes of a team composition: owner key, scope stamp and claims.
- A later team mentor can follow an authorized team commitment. It cites a team version only by reference, with a current access check (ADR 0163). It shows the version under **What Hephaestus used** (ADR 0157). 1.0 conversations load none.
- Four questions for the maintainer and the course owner are open before acceptance. They are staff visibility, the governing AI choice, erasure against team custody, and retention after revocation.

## Consequences

- Good: one review path for every tool, and evidence that stays openable after the source changes.
- Good: no standing provider grant and no invented repository.
- Bad: Hephaestus now stores submitted work, so it owns size limits, retention, withdrawal and erasure. ADR 0090 covers short-lived evidence copies, not this store.
- Bad: a member-supplied snapshot does not prove that the source holds it.
- Bad: each tool needs a normalizer, a server index and a read-only view.
- Bad: visual criteria stay unverified until someone designs visual evidence.
- Bad: until a team composition exists, a team reads observations that nothing ordered or reworded for it.
- Bad: a review setup is one more thing for staff to maintain.

## Confirmation

Not enforced yet. The implementation must add:

- An authority table as tests: each route, an outsider, a removed member and a guessed id.
- One anchor test with two citations for each adapter, with one bad quote that refuses the candidate.
- A test that a renamed or deleted element still resolves in its own version.
- A test that a missing source withholds and never records **Not met**.
- An architecture test: no person route, research export or public read returns a team observation. A staff route returns one only as ADR 0167 decision 3 allows.
- Erasure and withdrawal tests before any writer.
- A test that a seal with `OBSERVATIONS` starts no composer run, mailbox event or feedback row.
- Before a team composition: tests that its prompt holds no personal record and that it writes no result or evidence.
- Module and architecture tests: no review module imports a capture tool package or `project`.
- One review journey with two capture adapters. Practice version, observation shape and composition input stay the same.

Until each check exists, a reviewer compares team pull requests with decisions 2, 3 and 7 to 10.
These pull requests add a team route, a store or a capture package.

## Revisit trigger

Two shipped adapters need the same code outside their normalizer, index and view.
Or teams need evidence that a text citation cannot carry.

## Sources

- W3C, [Web Annotation Data Model](https://www.w3.org/TR/annotation-model/) §§ 4.2 and 4.3.
  A selector names a segment of a resource.
  A state names which version of a changing resource is meant.
  This ADR stores the version, and the server derives the selector.
  Thus no reader must recover the state from the source.

## Update — 2026-11-27: the team experience is a Team Mentor

The maintainer decided that January 2027 delivers a Team Mentor.
A team does not only read observations: the mentor of [ADR 0160](0160-a-sealed-review-hands-off-to-the-mentor.md) writes feedback about them, under the team scope of [ADR 0162](0162-a-team-owns-its-growth-record-in-its-workspace.md).
This update replaces decisions 11 and 12, and the second, fourth and fifth points under What this does not decide.
Decisions 1 to 10 and 13 stay.

### Replaced decisions

**Decision 11: each team seal chooses once.** A sealed review of a team item chooses `TEAM` or `OBSERVATIONS` at seal, and the server stores the reason. Nothing chooses again. `WORK_PLACE` does not apply, because a team item has no work place at a provider.

- `TEAM` applies to a requested review in an enabled workspace, when the conditions for a model run hold. These include the workspace's model assignment and payer.
- Without the course rule for AI (below), the review never seals. It ends with `TEAM_AI_NOT_PERMITTED`.
- With the course rule, the seal records `OBSERVATIONS` when another condition fails. It starts no composer and writes no mailbox event.
- The team then reads the observations and one fixed notice. No team view shows the reason.
- The reason stays on the record (`review_feedback.reason`) and in metrics.
- Under both values, the observations stay available as evidence. A person reads them in the anchored view and in a host.
- An answer that cites an observation also lists it under **What Hephaestus used**.
- `TEAM` is a new producer value beside those of ADR 0160 decision 1. A review of a person's work keeps the values of that decision.

**Decision 12.** The mentor composes team feedback from sealed observations. The owner is a team project in a workspace.

- A `TEAM` seal writes one `REVIEW_SEALED` event under the team's key. Retries, delivery keys and readback follow ADR 0160 and [ADR 0151](0151-each-external-write-has-one-delivery-key-and-is-read-back-never-retried-blindly.md).
- Practice Review still owns applicability, coverage, observations and the seal. The composer creates no evidence and changes no result.
- The composer reads the sealed observations. It uses no earlier team feedback.
- It writes feedback to the team review. It sends no work comment, contact or Slack message.
- Only current members can read the feedback. They can read reviews from before they joined.
- A member cannot read feedback that depends on unavailable work.
- The reader sees what Hephaestus used ([ADR 0157](0157-the-mentor-core-keeps-what-the-person-saves-and-each-answer-shows-what-it-used.md) decision 8).

### The team place

- Each team project has one mentoring place in the app, with one thread for each of its reviews.
- The team threads, messages and their SPI live in the `conversation` module, beside the personal conversation. `TeamThreadSequence` is part of that SPI.
- `project` keeps membership. The mentor writes through the port of the `conversation` module.
- A member can ask about a review in their own conversation. Their AI choice applies.
- The upgrade deletes earlier questions, answers, decisions and guidance, and the team feedback that rests on one of them ([#7601](https://github.com/hephaestus-build/Hephaestus/issues/7601)).
- The place gives no grade or score and assigns no person. It never claims that the group agreed because one person acted.
- A person can bring authorized team evidence into their personal conversation by reference. The server checks access at each load.
- Nothing personal moves into the team place.

These rows now apply in the table of decision 13:

| Context      | Module         | Owns                                                                                                                                | Never owns                                                    |
| ------------ | -------------- | ----------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------- |
| Conversation | `conversation` | the team threads, messages and their SPI, beside the personal conversation                                                          | evidence, observations, membership, composition               |
| Project      | `project`      | teams, membership, the receiving-team authority                                                                                     | capture, observations, team threads and messages              |
| Mentor       | `mentor`       | composition over sealed observations under the permitted scope, or silence. It writes through the port of the `conversation` module | evidence, observations, membership, team threads and messages |

### Withdrawal and erasure

- Withdrawal of a version also hides the feedback that cites it, and marks it stale. No later composition reads them.
- The versions that the member submitted stay with the team, without their name or notes.
- A member who leaves a team loses access at once. The versions that they submitted stay with the team.
- Each new store ships in three releases: tables and deleters, then erasure registration, then the first writer.

### Open until the maintainer and the course owner decide

Until each is decided, the maintainer's default of 2026-11-30 applies. It is a sensible default, not the strictest option.

- **Staff.** The workspace's staff read a team's versions, reviews, feedback, decisions and discussion messages (ADR 0167 decision 3). Thus they can support the team. Students are told this when the course starts. A student's private conversations stay private.
- **New members.** They see the team's full history, as in any shared team tool. Joining says so (ADR 0167 decision 3).
- **AI for team work: a course rule.** The team mentor is part of the course. A workspace admin turns on team AI for the course workspace. The setting is the team mentor (`teamMentorEnabled`). The team's work then goes to the course's approved AI option. The claim, each scan step, staging, each seal and each model call read the setting when they run. When an admin turns it off, these steps stop the next time that they run. Joining a team project says so in one line. There is no per-member gate and no extra prompt. A member's own AI choice still governs their personal conversations.
- **Without the course rule.** No model reads a team's work, the review included. The review ends with `TEAM_AI_NOT_PERMITTED`.
- **Erasure against team custody.** The erasure rule above applies.
- **Retention.** Team work and its feedback stay until 6 months after the course ends. Any current member may withdraw a version. The version and the feedback made from it are hidden at once, and the cleanup deletes them later. The team's recorded decisions stay, and their references to that version show as unavailable.

### Consequences of this update

- Good: personal and team mentoring share one pipeline, one retry contract and one provenance rule.
- Bad: January depends on the mentor runtime, its erasure gates and the release sequence.
- Bad: a member who does not want AI for their team work cannot opt out inside the course workspace.
- This replaces the earlier consequence about a team that reads observations until a composition exists.

### Confirmation of this update

Not enforced yet. Before the team mentor is enabled, tests must add these checks:

- An outsider gets the same refusal for a thread, an observation and a host. Members and staff are not outsiders.
- A canary personal goal and message reach neither the team place nor a team composer request.
- After a member leaves, their next personal load returns no team evidence.
- A retried seal gives one team revision.
- In a workspace without the course rule, a requested team review ends with `TEAM_AI_NOT_PERMITTED` and reaches no model.
- After an erasure, the team reads the member's submitted versions without the member's name or notes.
- After a member leaves, the team still reads the versions that the member submitted.
- Another current member withdraws a version. The version and its feedback are hidden at once, and the cleanup deletes them.
- No team step writes to Slack.

## Amendment of 2026-12-07: only current team members read team work

**Status of this amendment:** Accepted (Felix, 2026-12-07, voice). The rest of this ADR stays proposed.
[ADR 0167](0167-a-project-has-one-reviews-workflow.md), amendment of 2026-12-07, owns the read rule. This amendment applies it to this ADR.

- **Readers.** The current members of a team project read its shared work: its versions, reviews and feedback.
  Each cited source must still allow the read. The date of a join does not limit the read.
- **Coaches.** A coach who belongs to the team is a member. A workspace admin who is a member reads as a member.
- **A workspace admin outside the team reads no team content.** The admin sets up the team and sees the run status of its reviews, with no content.
  A practice trial on the team's work follows this rule ([ADR 0118](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md), amendment of 2026-12-09).
- **This replaces these clauses:**
  - § Decision drivers: "and the workspace's staff".
  - § What this does not decide: staff visibility is no longer one of the open questions.
  - Decision 3: "For a read, the staff role also passes".
  - Decision 7: no staff view of team observations exists.
  - § Confirmation: a staff route returns no team observation.
  - § The team place: "The workspace's staff also read it" and "or the staff role".
  - § Open until the maintainer and the course owner decide: "Staff" is replaced by these rules. "New members" (the full history) is decided as written.
  - § Confirmation of this update: staff who are not members are outsiders.

## Amendment of 2026-12-02: a private answer from team evidence

**Status of this amendment:** Accepted (Felix, 2026-12-02). The rest of this ADR stays proposed.

- A private answer that uses team evidence is deleted only in two cases. The version ends (withdrawn or expired), or the person's own erasure removes it. Leaving the team, turning off the team mentor and switching models only hide its evidence labels. The control that asks privately about a team review does not ship in 1.0.

## Amendment of 2026-12-24: a member reviews their own captured work

**Status of this amendment:** Proposed.

A member of a workspace can capture work and get a private review of it, without a team project.
Decisions 1, 3, 7 and 10 above describe the work of a team. This amendment adds a second owner beside the team: one member.
The rules for team work do not change.

1. **The owner is one member.** The work belongs to the member's account in one workspace.
   It has its own two stores, `captured_work` and `captured_version`, under the owner row policy of [ADR 0127](0127-every-record-and-route-resolves-to-concrete-readers.md).
   A captured version is immutable. A change is a new version. The first kind is `design.board`.
2. **What the server knows about the source.** The editor does not give a file or a version of the source tool.
   The record holds the captured bytes, their digest, the time of the capture and a random source key.
   It also holds whether the editor sent the whole page or a part of it. The same bytes with the other value are a new version.
   Text about it says when the member captured it. It never names a version of the source tool.
3. **The review.** Its audience is `PERSONAL` and its version kind is `SUBMITTED_VERSION`. The pair marks a private review.
   The member chooses the practices, from the practices of the workspace for this kind that are ready to run. No review setup applies.
   The review shows observations. No composer runs.
4. **No result names a person.** A capture does not say who wrote each part.
   Thus the observations of a private review reach no standing, trend, activity figure, count or research export.
   The review itself is in the number of reviews that the staff see.
5. **Readers.** The member who asked reads the review, and only while they are a member of the workspace. Their own export holds it also later.
   Anyone else gets the same answer as for an unknown review. Staff see its status, its cost and its day, and no title, practice text or observation.
6. **AI.** Two rules apply together, at the request and again at each run.
   The workspace permits AI on shared work (`teamMentorEnabled`), because the board can hold other people's words.
   The AI choice of the member who asks applies in full, although no result names them.
7. **Reverses.** A captured version is deleted 90 days after its capture, with the results that rest on it.
   The member can delete the work earlier, with all its versions, also after they left the workspace.
   From then on nobody can read the results of its reviews, and an hourly job deletes them.
   A review that runs at that time stores no result.
   The debug transcript of a run can hold text of the work. It keeps its own limit of 24 hours, so it can outlive the delete by that time.
   Erasure of the member and purge of the workspace delete the work, its versions and the reviews' results.
8. **A limit for each member.** The stored content of one member is at most 20 MiB over all workspaces.
   A capture over the limit is refused. The refusal names the delete.
9. **One sequence of ids.** `team_item` and `captured_work` take their ids from one sequence, `submitted_work_id_seq`.
   Readers that look up submitted work by its id then cannot confuse the two stores.

### Considered options for the private review

- **A team project of one person.** It needs no new store. But the team reads its content, and an erasure keeps the version with the team. An admin must also create the project.
- **An owner column on `team_item`.** One store would then have two access rules and two erasure rules.
- **Two stores of its own (chosen).** The owner row policy covers every row, and erasure deletes every row.

### Consequences of this amendment

- Good: a member can use the review alone, and before anyone sets up a team project.
- Good: a team's stores and routes stay as they are.
- Bad: two families of stores hold submitted work, so a change to submitted versions must consider both.
- Bad: the board can hold the words of people who did not ask for the review. The preview answer has the text that says so. The editor must show it, and the member can leave parts out.

### Confirmation of this amendment

- `HostBoardReviewControllerIntegrationTest` covers the readers, the AI rules, the request keys, the limit, the delete and the purge.
- `TeamContentCanarySweepIntegrationTest.shouldServeAPrivateReviewsContentOnlyToTheMemberWhoAskedForIt` calls every read route as each reader.
- `TeamReviewResultReadersIntegrationTest.shouldCountAPrivateReviewInNoStandingTrendActivityFigureOrResearchExport` covers rule 4.
- `ReviewModelBindingsAdapterTest` covers the model choice, and that the model choice for team reviews stays the same.
- `CapturedWorkExpirySweeperIntegrationTest` and `EndedVersionResultSweeperIntegrationTest` cover the end by age.

## Update — 2026-12-27: a partial capture holds back no claim

**Status of this update:** Accepted (coordinator, 2026-12-27).

Decision 6 no longer requires a source captured whole for a claim that something is absent.
A line beside the observation says what was not read.
[ADR 0178](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md#update--2026-12-27-a-partial-capture-holds-back-no-claim) has the decision.

## Amendment of 2026-12-28: team projects are removed and a board has one audience

**Status of this amendment:** Accepted.

Team projects are removed ([#7602](https://github.com/hephaestus-build/Hephaestus/issues/7602)). Every rule above about a team project, its work, its reviews, its readers or its retention is history.

The upgrade deletes all stored data of team projects. It also deletes boards sent before the upgrade, with their reviews, observations and feedback. Practices stay. Finished data exports of affected members expire. These members can request a new export.

Some rules of the amendment of 2026-12-24 still hold.
These are the store of captured work, the limit, the deletion of a copy after 90 days, and results that name no person.
These rules change:

1. A board has no owner account. It is one `captured_work` row for each workspace and board key. Each copy that a member sends is a `captured_version` with its sender.
2. A current member of the workspace reads all reviews of a board and can ask for a new one.
   For this, the member signs in to the plugin and has the board's key. The member who asked has no further right in the plugin. Their data export holds the observations on the copies that they sent.
3. The mentor writes one feedback for everybody on the board.
4. The AI choice of the member who asks applies to the review.
   Nothing personal of that member goes into the model call.
5. The workspace setting is `boardReviewsEnabled`.
