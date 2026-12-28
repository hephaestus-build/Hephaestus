# ADR 0118: A workspace keeps its practices in one repository, and a trial reviews a draft practice without recording an observation

**Status:** Accepted
**Date:** 2026-11-16
**Authors:** Hephaestus maintainers

**Amends:** [ADR 0085](0085-an-observation-has-one-of-four-outcomes-and-standing-reads-the-newest-decision.md) (standing skips observations sealed in feedback mode Off), [ADR 0110](0110-a-workspace-admins-mcp-client-configures-practices-through-the-workspace-mcp-endpoint.md) (trial output, and practices that a repository writes)

**Amended by:** [ADR 0199](0199-practices-are-edited-in-hephaestus-and-no-repository-edits-them.md): the repository part ends. Decisions 2 to 5 no longer apply, and decision 1 and decisions 6 to 13 hold ([update of 2026-12-24](#update--2026-12-24-no-repository-edits-practices)). The [amendment of 2026-12-07](#amendment-of-2026-12-07-a-new-practice-version-and-standing) (accepted, Felix 2026-12-07, voice): a new practice version and standing. It changes decision 5 and [ADR 0085](0085-an-observation-has-one-of-four-outcomes-and-standing-reads-the-newest-decision.md)'s standing. The [amendment of 2026-12-09](#amendment-of-2026-12-09-a-trial-runs-on-one-item-or-on-one-case) (accepted, the coordinator 2026-12-09): a trial runs on one item or on one case. It changes decision 8, and ADR 0110's trial output for a case trial. The [amendment of 2026-12-15](#amendment-of-2026-12-15-an-mcp-client-proposes-changes-to-review-criteria) changes how an MCP client creates a practice and proposes edits. The [amendment of 2026-12-22](#amendment-of-2026-12-22-no-trial-is-mandatory) (accepted, the coordinator 2026-12-19) replaces its rule that a trial must finish first. The [amendment of 2026-12-22 on stopping](#amendment-of-2026-12-22-an-admin-stops-a-practice-and-resumes-it) adds a stopped state. It changes decision 7. The [amendment of 2026-12-24](#amendment-of-2026-12-24-tried-is-about-the-question) says when a practice counts as tried. It changes the amendments of 2026-12-09 and 2026-12-15. The [amendment of 2026-12-24 on queries](#amendment-of-2026-12-24-queries-name-the-state-and-no-filter-hides-drafts) (accepted, the coordinator 2026-12-24) removes the filter that hid drafts. It changes decision 7 and the amendment of 2026-12-22 on stopping.

**Builds on:** [ADR 0028](0028-source-synced-practice-catalog.md) (catalog layers), [ADR 0055](0055-practice-scripts-use-one-result-contract.md) (the script contract), [ADR 0083](0083-each-purpose-uses-one-governed-model-and-every-call-is-counted.md) (purses, caps and the AI ceiling), [ADR 0086](0086-a-practice-review-stages-seals-then-composes-and-each-stage-records-why-it-stops.md) (review stages), [ADR 0105](0105-generated-text-carries-a-signed-provenance-record.md) (signed records)

## Context

A team must be able to write a practice, try it on real work and improve it before it judges anyone.
Today an admin edits a practice only in the web app or through MCP.
A changed definition shows its effect only in the next real review, and that review can reach a developer.

Teams also want their practices next to their code, changed through pull requests.
The bundled catalog is already kept in Git: definitions, guides, visuals and scripts, with labeled outcome cases in the test tree.
A file must not become a second practice model.

Feedback mode Off is the natural place to watch a new practice before it reaches people.
The user docs say that with Off, no feedback reaches the work, practice pages or conversations.
However, standing still counts observations of practices in feedback mode Off.

## Decision drivers

- **Feedback earns trust or it is not sent.** A trial must not create an observation, a standing or feedback.
- **One practice model** (ADR 0085). A file is a second editor of the same definition.
- **Configuration comes from the default branch,** never from the work that it judges.
- **A labeled judgment about a person's work** stays as private as an observation.
- **Every action has its reverse.**

## Considered options

1. **A `.hephaestus/` folder in each monitored repository, with practices scoped to their repository.** It needs slug namespacing across repositories and a new selection predicate. It has no home for Slack and Outline practices.
2. **One practice repository for each workspace (chosen).** Practices of every kind are workspace practices. The review scope and Applies when scope them. A `repository` clause in Applies when can come later, by addition.
3. **Configuration from the commit of the pull request.** A pull request could then turn off the practice that judges it. Rejected.
4. **A separate trial model and runner.** It needs a second capture, admission and run record, which must agree with production. Rejected.
5. **A review with origin `TRIAL` that never seals (chosen).** Capture, the runner and admission are the production code. The database refuses a result for a trial.
6. **A run of the draft practice beside the live version on real events.** Two versions would hold claims on one item and developer, which ADR 0085 decision 10 forbids. Rejected.
7. **A fourth feedback mode for watching a practice.** It doubles a concept that feedback mode Off already defines. Rejected.
8. **Case files that name real pull requests.** They publish a labeled judgment about a named person's work, and they break on another instance. Rejected.
9. **An unsigned marker with the observation on each provider comment, for coding agents.** ADR 0105 rejected unsigned flags, because anyone can forge one. Rejected.

## Decision

### Practices in a repository

1\. **A practice file is a serialization of the definition.**

- The folder `<slug>/` holds `practice.md`: YAML front matter, and the criteria as the Markdown body.
- The folder can also hold `guide.md`, `visual.svg` and `script.ts`.
- The front matter is a closed shape. It holds `format`, `kind` and `group`, and the other fields of `PracticeDefinition` under their own names.
- The folder name follows the slug rule of `@ValidPracticeSlug`.
- A parsed definition passes the same validators as a save in the web app.
- A validator that calls no model reports each error with its file, line and column. It is a script and an MCP tool.
- Every bundled practice serializes to a folder and parses back to an equal definition.

2\. **A workspace has at most one practice repository.**

- The review settings store it: any monitored repository, and a directory with the default `.hephaestus/practices/`.
- Hephaestus reads the directory from the default branch only.
- It reads on a push that changes the directory, on the scheduled sync and on request.
- The sync goes one way, from the repository to the workspace.

3\. **Each active practice is edited in one place:** Hephaestus or the repository.

- The web app and the MCP write tools refuse to change a practice that the repository edits.
- A folder never takes over an active practice that is edited in Hephaestus.
- **Move to repository** hands an active practice to its folder on the default branch.
- **Edit in Hephaestus** hands it back with its current version. The sync then ignores its folder.
- A version records the commit that it came from. A new version comes only from a changed definition.

4\. **A broken or removed file deletes nothing.**

- With an invalid folder, a practice keeps its current version, and the sync reports the error.
- A removed folder adds a version with Reviewed by Nobody. A restored folder adds a version from the file.
- When the practice repository is unset, its practices become edited in Hephaestus. Move to repository hands each one back.

5\. **The repository owns the definition, the kind and the group.**

- The workspace owns the feedback mode, the position and the state.
- A new repository practice starts in feedback mode Off.
- A changed practice keeps its mode, so a live practice changes on merge.
- The sync report says when a merged definition has a review digest that no trial used.

### Feedback mode Off counts for nobody

6\. **Each review practice records its effective feedback mode when the review seals.**

- An observation sealed in Off neither counts nor hides a live observation in standing ([ADR 0085, update of 2026-11-16](0085-an-observation-has-one-of-four-outcomes-and-standing-reads-the-newest-decision.md)).
- A later change of the mode does not change the classification of an earlier observation.
- Admin views show an observation of a practice in Off as they show any other. Since December 2026, they leave out the observations of personal reviews ([ADR 0125, amendment of 2026-12-06](0125-hephaestus-is-never-a-performance-instrument.md#amendment-of-2026-12-06-ordinary-roles-validate-and-staff-reads-follow-decision-3), item 5).

### Trials

7\. **A practice can be a draft practice.**

- No event, schedule, scan or request selects a draft practice, and members do not see it.
- The entity carries a framework filter on the state. An architecture test fails on a native query that reads practices without the state.
- A tried definition of an existing practice is a version that is not current. History views list the versions that were current. Since the [amendment of 2026-12-27](#amendment-of-2026-12-27-an-admin-saves-publishes-and-uses-a-version), they also list a published version that waits for its first use.
- The sync activates a draft practice that has the same slug. An admin can delete a draft practice at any time, because it has no observations.

8\. **A trial is a review with origin `TRIAL`.**

- A trial has one practice version and one item.
- It passes the checks of Request review, except delivery. These include the AI choice of every person whose work it reads.
- Capture, the runner and admission are unchanged. A trial never seals and never composes.
- The database refuses a result for a trial review. The origin, report and requester constraints admit `TRIAL` by name.
- The review report keeps the outcome, or the reason why the trial stopped, for `hephaestus.practices.trials.retention` (default 30 days).
- The erasure of the developer whose work a trial read removes the trial.
- In 1.0 a trial reads GitHub and GitLab work only.

9\. **A trial spends from the same purse, under the same caps, and is reported apart.**

- A trial that an admin starts runs in the batch band, as Request review does.
- The trials of a workspace share a number of run subjects that an instance property sets, so only that many run at once. The update of 2026-11-17 changes this.
- Production metrics, standing and coverage exclude trials.

10\. **Only workspace admins can try a practice.**

- The REST handlers are the contract. The web app uses them.
- The MCP tools map to them (ADR 0110 decision 15) and need `practices:write`.
- [ADR 0110, update of 2026-11-16](0110-a-workspace-admins-mcp-client-configures-practices-through-the-workspace-mcp-endpoint.md) states what a trial tool returns.

### Cases and evals

11\. **Ichnaea decides on changes to the bundled catalog.**

- In 1.0 the decision is the practice-review suite of the label `eval:practice-review`. It is label-only and does not block.
- It compares main's catalog with the catalog of the pull request, on the outcome cases of each touched practice.
- Hephaestus pins the signed build branch of Ichnaea by commit.

12\. **When cases for workspace practices ship, a labeled case about real work stays in the workspace.**

- Admins see a case, as they see an observation.
- An export for Ichnaea carries opaque case ids. It carries no name, handle, work address, quote or note.
- Only synthetic snapshot cases can live in files.
- The server-side eval runs its trials in the background band.

### Agents

13\. **Coding agents read the practice files.**

- Agents also use the existing read tools and the review threads that they already act on.
- Hephaestus adds no unsigned structured marker to provider comments.
- A signed, structured agent surface needs its own decision.

## Consequences

- An admin can improve a practice on real work, and no developer's history changes.
- A repository is a second editor with no second model. Observations keep the version that judged them, and each version records its commit.
- The schema gains these facts:
  - the practice repository and its directory, in the review settings;
  - the state of a practice, and where it is edited;
  - the commit of each version;
  - the feedback mode at seal of each review practice;
  - the origin `TRIAL`.
- Bad: a workspace that used Off to keep counting quietly loses that use.
- Bad: anyone who can merge into the default branch of the practice repository changes what judges people. That person also ships practice scripts that run in the review sandbox and spend the AI budget.
  - An MCP client reads that criteria text as configuration.
  - The admin docs say so. Branch protection is the control.
- Bad: an MCP client with `practices:write` reads trial output, which an admin's model then processes. Until its [update of 2026-12-23](0110-a-workspace-admins-mcp-client-configures-practices-through-the-workspace-mcp-endpoint.md#update--2026-12-23-a-trial-shows-its-full-result-to-the-admin-who-runs-it), ADR 0110 limited it to work whose people all chose **Cloud**.
- After 1.0, each with its own trigger:
  - snapshot cases in files;
  - try on a local diff;
  - the validation comment on pull requests;
  - the command-line client;
  - `practices_for_change`;
  - member-scoped MCP;
  - promotion into a catalog;
  - the server-side eval.

## Confirmation

`McpToolHandlerParityArchTest#everyMcpToolCarriesTheAuthorizationOfTheHandlerItStandsFor` fails when a trial tool requires less than its REST handler (decision 10).
`McpPracticeToolsIntegrationTest#shouldDeclareClosedOutputSchemas` fails when a tool's output schema admits a field that it does not declare (decision 10).

Not enforced. Each other rule gets its check in the pull request that ships it, and this section then names the test:

- decision 1: the round trip over the bundled catalog;
- decision 6: a standing test that skips an observation sealed in Off;
- decision 7: `DraftPracticeFilterArchTest` fails on a native read of practices that names no state, and `PracticeDraftControllerIntegrationTest` fails when selection or the practice catalog sees a draft, or when a tried version becomes current or enters the history.

Decisions 2 to 5 ended on 2026-12-24, and their tests with them.

Decisions 8 and 9 are enforced:

- `ResultAdmissionIntegrationTest#shouldRefuseInTheDatabaseAResultForATrial` fails when the database admits a result for a trial.
- `ResultAdmissionIntegrationTest#shouldKeepATrialCandidateInItsReportAndWriteNoResult` fails when a trial writes a result, feedback, a feedback copy or an outbox action, or publishes `ReviewCompleted`.
- `ReviewRequestPinIntegrationTest#shouldRecordATrialOfOnePracticeForItsRequesterAndRefuseASecondWhileItRuns` fails when a second trial runs at once, or when a trial blocks a requested review of the same work.
- `PracticeTrialControllerIntegrationTest` fails when a member who is no admin starts a trial, when the developer's practice page shows a running trial, or when retention keeps a report past its period.

Until then, a reviewer rejects a diff that writes a result for a trial, selects a draft practice, or counts an observation sealed in Off.

## Update — 2026-11-17: how many trials run, and what retention removes

The pull request that ships trials changes two bullets.

- **Decision 9: at most `hephaestus.practices.trials.max-active` trials of a workspace are queued or running at once** (default 1). Another trial is refused until one ends.
  A shared run subject cannot bound them: a subject also keys the sandbox, so trials of different work would share one.
- **Decision 8: retention and erasure clear a trial's report.** They do not delete the trial.
  The report is what cites someone's work.
  The trial's row stays, as every review's row does, and job retention removes its jobs and runs.
- A practice script sees a trial as origin `REQUEST`, so a script never behaves differently on trial.

## Update — 2026-11-22: Sync now, its report and its tools

The pull request that ships Sync now settles these points of decisions 2–5.

- **Sync now needs no recent sign-in.** It applies only the default branch of the repository that an admin set with a recent sign-in. A later change adds a sync on push, which runs without anyone.
- **The sync report is stored with the practice repository.** It holds the commit, the time and a status for each folder: created, updated, unchanged, taken over, edited in Hephaestus, invalid (with each problem), retired, or retire refused. A change of the repository or the directory clears it.
- **A practice that changed while the folders were read is left alone.** The read records when it began. A practice created, moved to the repository or given a version after that time is reported as `CHANGED_DURING_SYNC`, and the sync neither changes nor retires it, so an older read never stops reviewing a practice that an admin just moved. The next sync decides from a fresh read.
- **Decision 5's flag is `untried` on each created, taken-over or updated entry.** It is true when the sync made a new current version and no trial of the practice ran its review digest to the end. A trial that is still running, failed or was withheld does not count.
- **A practice whose current version fails the checks of a save is not retired.** An example is a version on an older source contract. Its Nobody version would fail the same checks, and the failed write would stop every later sync. The report says retire refused, and the other folders apply.
- **A sync applies only if no other sync finished while it read.** An older read could otherwise undo the changes of a newer commit. It answers 409, and the admin syncs again.
- **A missing directory changes nothing.** The report says that the default branch has no such directory. Only a folder that is gone from a directory that exists retires its practice. A wrong directory is more probable than the removal of every practice. Git keeps no empty directory, so a repository keeps another file there to retire its last practice.
- **A folder with a group that the workspace does not have is invalid.** It changes nothing, as Move to repository refuses it. A warning would let the repository and the workspace disagree about the group.
- **A taken-over draft practice gets a new version with the commit,** also when the definition is equal. The review digest stays the same, so its trials still match.

The tools follow [ADR 0110](0110-a-workspace-admins-mcp-client-configures-practices-through-the-workspace-mcp-endpoint.md) decision 15:

| Tool                       | Maps to                             | Role                     | Reverse                                                                                        |
| -------------------------- | ----------------------------------- | ------------------------ | ---------------------------------------------------------------------------------------------- |
| `get_practice_repository`  | `PracticeRepositoryController.get`  | admin, `practices:read`  | read                                                                                           |
| `sync_practice_repository` | `PracticeRepositoryController.sync` | admin, `practices:write` | revert the change on the default branch, and sync again. A removed folder retires its practice |

The report holds workspace configuration and operational facts only: slugs, file names, problem codes and messages, and the commit id.
Anyone who can merge into the default branch wrote the folder names, so the tool descriptions mark them as configuration text to treat as data.

## Amendment of 2026-12-07: a new practice version and standing

**Status of this amendment:** Accepted (Felix, 2026-12-07, voice).

- **The exact version.** Each observation keeps the practice version that it was made under, and each feedback keeps it through its results. A result records it today (`result.practice_version_id`). A new version never rewrites an earlier observation, feedback or standing.
- **A clarification of wording keeps continuity.** Standing reads observations of the earlier version and of the clarified version together.
- **A change to the standard starts a new line.** Standing shows observations under the changed standard apart from earlier ones. It does not rewrite or recount the earlier standing.
- **How a version records its kind is open.** The person who makes the version knows whether it changes the standard. Until a version records this, every new version counts as a change to the standard. Standing then never mixes two standards, and continuity waits for that record. This default ends when a version records its kind.
- **This changes these clauses:**
  - Decision 5, "A changed practice keeps its mode, so a live practice changes on merge": the mode stays, and standing follows the rules above.
  - [ADR 0085](0085-an-observation-has-one-of-four-outcomes-and-standing-reads-the-newest-decision.md): standing reads the newest decision within one standard, not across a change to the standard.

**Confirmation of this amendment:** tests before release.

- A new version leaves every earlier observation, feedback and its standing unchanged.
- After a change to the standard, standing shows the new observations apart from the earlier ones.
- Once a version records its kind: a version that records a clarification of wording keeps one standing across both versions.

## Amendment of 2026-12-09: a trial runs on one item or on one case

**Status of this amendment:** Accepted (the coordinator, 2026-12-09).

An admin can try a draft practice on a saved case through the same review path.
This changes decision 8, and the trial output rule of [ADR 0110](0110-a-workspace-admins-mcp-client-configures-practices-through-the-workspace-mcp-endpoint.md) for a case trial.
Options 4 and 8 stay rejected: a trial keeps one runner and one admission, and no case names real work.

- **A trial has one practice version, and one item or one case.**
  A case trial is a review with origin `TRIAL` and kind `CASE`.
  It references a `practice_case` row and has no item.
- **The item is a GitHub or GitLab item with roles, or a `team.*` item whose descriptor is reviewable.**
  A trial of a team item reads one submitted version.
  Only the admin who started it reads what it found (the coordinator, 2026-12-11).
  [ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md), amendment of 2026-12-07, clarifies this: the admin reads it only while they belong to the team.
  The team AI rule must permit it too.
- **Only the admin who started a trial learns that it exists.**
  To another admin, the trial reads as unknown in the trial detail, the review list and detail, coverage, lineage, item history, feedback checks, and the review queue.
  This includes the MCP tools `list_reviews`, `get_review`, `get_review_queue`, and `get_review_health` (the coordinator, 2026-12-11).
  Queue totals and stall detection count all jobs in the workspace. The queue head and the oldest wait in the queue and health reports use only reviews that the reader can see.
- **A case trial runs only on a synthetic case.**
  A synthetic case is invented work that names no person.
  A labeled case about real work (decision 12) cannot run as a case trial.
- **The database enforces the shape.**
  `item_id` is null if and only if the kind is `CASE`.
  A `CASE` review has origin `TRIAL` only.
- **A `CASE` review never writes a result or an observation, and never seals.**
  The database refuses a result for a trial, so it also refuses an observation.
  "A trial never seals" is a rule in code (decision 8), and the implementing pull request adds its check.
- **A case is staged as the server captures work.**
  The staging writes the same files that a capture writes: a checkout with its witnesses, the record and the folder index.
  So the runner and admission cannot tell a case from captured work, and they do not change.
- **A case trial returns its full trial output.**
  The fields are those of ADR 0110, as every trial returns them since its update of 2026-12-23.
  A synthetic case is about no one, so no AI choice applies to it.

Rejected: a synthetic item row for each case.
It would leak into item queries, profiles and erasure inventories.

A team item is a team's board, as the team submitted it, so a trial of it reads what a team review reads.
It pins the newest submitted version that can still be read, or the version that the admin names.
A version of another item is refused as an unknown item, so a refusal shows nothing about another team's work.
The audience is the team that owns the item, as in a team review.
Origin `TRIAL` seals nothing for a team item too: no observation, no feedback, no standing and no team decision reference.
The team AI rule decides whether a model reads the board, as in a team review.
With the rule off, the trial ends with `TEAM_AI_NOT_PERMITTED` before a model call.
The web app and the admin's MCP client show the outcome, problems and citations only while that rule permits it and the admin still belongs to the team.
Each member's AI choice does not apply, because the board is the team's shared work.
The team's own review pages do not list the trial or open it, because a trial is the admin's experiment and no review of the team.
When the version ends, the trial shows nothing that it found, as with the results of a team review ([ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md)).
The cleanup of ended versions then clears the trial report, because the report can quote the version.

Not enforced yet. The pull request that runs a case as a trial adds these checks:
the CHECK row tests, EnumColumnConstraintIntegrationTest, SchemaIndexIntegrationTest and DataIsolationArchitectureTest.
It also adds a refusal test for each write on a `CASE` review, and a test that a case trial never seals.

## Amendment of 2026-12-15: an MCP client proposes changes to review criteria

A client receives write access when it connects. An admin can miss a change to the evidence or the judgement in a later call.
This amends decisions 7 and 10 and the write tools in ADR 0110.

- `create_practice` returns a draft, as a new folder does. Undo it with `remove_practice_draft`.
  Only a complete trial with a finished practice assignment (`TRIAL`, `COMPLETE`, `DONE`) on the exact current version permits `put_practice_in_use`.
  A matching digest alone does not qualify. Clearing the report does not undo a trial.
- For a practice in use, `update_practice` saves the whole edit beside the current version when it changes the name, `guidance.whyItMatters`, criteria, applicability, attribution, reads, script, scan or review limits.
  These fields decide which evidence counts and what judgement to make.
  The tool returns the current definition and a `proposedVersionId` to try.
  The agent receives the name and `guidance.whyItMatters` as context. The review digest includes both (ADR 0085 decision 3).
  Other guidance, timing, line notes and feedback mode can change directly. The reviewer choice could too, until the update of 2026-12-27 in ADR 0110.
- A workspace admin can create, edit or put a practice in use directly in the web app.
  Show whether the version finished a trial. Only its requester can read the outcome.
  Approval of a proposed definition appends a new current version. The immutable trial version stays out of history.
  Show saved proposals that differ from the current definition, even after later edits.
  A client that submits the same definition again gets the same version to try.
  The workspace lock serializes draft saves and activation. The web app names the version the admin saw.
- Repository review authorizes the merged folder. Sync keeps its digest warning.
  Catalog adoption, reset and releases use the catalog's review. Existing practices, seeds and team review setup need no conversion.

`McpWriteToolsIntegrationTest` checks the version, isolation of trial details and the live definition.
`PracticeDraftControllerIntegrationTest` checks workspace isolation and stale approval.

## Amendment of 2026-12-22: no trial is mandatory

**Status of this amendment:** Accepted (the coordinator, 2026-12-19).

The web app let an admin put a draft in use without a trial, and an MCP client could not.
A mandatory trial invites empty runs.

- `put_practice_in_use` needs no trial. This replaces the condition of the amendment of 2026-12-15.
- That condition now decides only the warning: the web app shows it before the step, and the tool returns it in `tried` and `warning`.
- The tool takes an optional `expectedVersionId`, as the web app sends it. If the draft changed since, it stays a draft.
- Each kind of work states in `ReviewCapabilities.triable` if an admin can try a practice on it. This replaces the rule for the item in the amendment of 2026-12-09. The kinds are the same.

`McpWriteToolsIntegrationTest#shouldPutADraftInUseThroughEitherDoorAndSayWhetherATrialGaveAnAnswer` fails when the two doors differ.

## Amendment of 2026-12-22: an admin stops a practice and resumes it

To stop a practice, an admin had to set Reviewed by to Nobody.
That changed the definition and wrote a version.
This amends decision 7.

- `practice.state` has a third value, `STOPPED`. The permitted moves are draft to active, active to stopped, and stopped to active. A practice in use never becomes a draft.
- The state is not part of the definition. A stop and a resume keep the version, the review digest, the results, the feedback mode and the group.
- The framework filter hides drafts only. A stopped practice and its results stay visible. A native query says `state <> 'DRAFT'`.
- A stopped practice acts like a practice that nobody reviews: no event, schedule, scan or request selects it, and it has no standing. A trial of it is permitted, because an admin asks for it.
- A queued review starts without the practices that were stopped after it was asked for. Each is withheld with `PRACTICE_STOPPED`. A review with nothing else left ends without a model call.
  A review that already runs finishes. A scan that already runs leaves the practice out of the files that it has not started.
- The feedback gate refuses feedback of a stopped practice with `PRACTICE_STOPPED`, when it is composed and when it is sent. Delivered feedback stays readable.
- A resume replays nothing. `practice.stopped_at` keeps the time of the last stop. A review that was asked for by then starts without the practice, and its undelivered feedback stays unsent.
  Without that time, a card that waits for the person's next visit, or a review that waits in the queue, would come back after a stop and a resume.
  Feedback on the work can be posted in part. After a stop, the copies that were not posted stay unsent too. A posted copy can still be withdrawn and restored after the resume.
- A question of a team member is a new request. After a resume, its answer can use the results of a review from before the stop, also when the team's post left them out. Each team member can already read those results.
- Reviewed by Nobody stays for a practice that offers guidance only.

`ReviewGateTest` fails when a request selects a stopped practice, `ScmEventReviewIntegrationTest` when an event does, and `ScanEndToEndIntegrationTest` when a scan does.
`ReviewEndToEndIntegrationTest` fails when a queued review measures a stopped practice, also after a resume, or when a stop ends a review that already runs.
`FeedbackGateIntegrationTest` fails when the gate permits waiting feedback of a stopped practice, also after a resume, or when it refuses feedback that has a posted copy after a resume.
`FeedbackCopyDeliveryIntegrationTest` fails when a send or a retry posts the rest of feedback that was posted in part.
`PracticeCatalogControllerIntegrationTest` fails when a stop changes the version, digest or feedback mode, or when a member or an admin of another workspace can stop a practice.

## Update — 2026-12-24: no repository edits practices

[ADR 0199](0199-practices-are-edited-in-hephaestus-and-no-repository-edits-them.md) ends the repository part of this record.
A practice is edited in Hephaestus only.

| Part of this record                       | Now                                                                                                                                      |
| ----------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------- |
| Decision 1, the practice file             | Holds. It is a format for download, for the check of a folder and for a draft from an MCP client.                                        |
| Decisions 2 to 5, the practice repository | End, with their confirmation and the [update of 2026-11-22](#update--2026-11-22-sync-now-its-report-and-its-tools).                      |
| Decision 6, feedback mode Off             | Holds.                                                                                                                                   |
| Decision 7, draft practices               | Holds, except that no sync puts a draft practice in use.                                                                                 |
| Decisions 8 to 12, trials and cases       | Hold, with their updates and amendments.                                                                                                 |
| Decision 13, coding agents                | Holds. An agent reads the files that `export_practice` gives.                                                                            |
| The amendment of 2026-12-07               | Holds for each change of a practice in Hephaestus. It names decision 5 only for the feedback mode, which a changed practice still keeps. |
| The amendment of 2026-12-15               | Holds, except the sentence about a repository review and a sync.                                                                         |

The first revisit trigger, more than one repository, no longer applies.

## Amendment of 2026-12-24: "tried" is about the question

**Status of this amendment:** Accepted (2026-12-24).

"Tried" had two meanings.
The app and the MCP client asked for a complete trial of exactly the current version.
A sync, which [ADR 0199](0199-practices-are-edited-in-hephaestus-and-no-repository-edits-them.md) ended, asked for a trial of the same review digest.
It also counted a trial whose answer admission refused.
Thus, in the app and the client, a corrected word in the guidance made a tried practice "never tried".

- **A trial counts for each version of its practice that asks the same question.** The question is what the review digest covers.
  Two accepted pins of the same sources ask the same question.
  This replaces "on the exact current version" and "A matching digest alone does not qualify" in the amendment of 2026-12-15. That rule was for a mandatory trial, and no trial is mandatory.
- **There are four answers:** `NOT_TRIED`, `RUNNING`, `NO_ANSWER` and `ANSWERED`.
  `ANSWERED` needs a complete trial whose answer admission accepted. Clearing the report does not undo it.
  A trial that was refused, stopped or failed gives `NO_ANSWER`.
  If trials of one question ended differently, the last of these answers in this order counts.
- **Each answer except `ANSWERED` is a warning.** It stops nobody.
  This replaces `tried` in the tools and in the web API with `trialState`.
- **Each workspace admin sees the answer.** Only the admin who started a trial gets its ID and reads what it found.
  This changes "Only the admin who started a trial learns that it exists" in the amendment of 2026-12-09.
  Another admin can now conclude that a trial exists, but the answer names no ID, no item and no admin who started it.
  An admin who left a team also sees the answer. They can conclude that their own trial gave no accepted answer, but they learn nothing about the work.

`TriedQuestionsTest` checks the rule.
`PracticeTrialControllerIntegrationTest` changes each field of the question, one at a time, and fails when a trial still counts.

## Amendment of 2026-12-24: queries name the state, and no filter hides drafts

**Status of this amendment:** Accepted (the coordinator, 2026-12-24).

Decision 7 and the amendment of 2026-12-22 said that a framework filter hides drafts.
Hibernate does not keep the plan of a query while a filter is enabled in the session, whatever the query reads.
The filter was enabled in every session, so the server translated each JPQL read into SQL again on every call.
Without a filter, Hibernate can keep the plan of a read, but not of a read with a list parameter or an entity graph.

- The filter is gone. Each query of the practice repository names the state, or has `WithDrafts` in its name.
- A query leaves out `DRAFT`. It does not ask for `ACTIVE`, so a stopped practice stays visible.
- What a draft reaches does not change.

`DraftPracticeFilterArchTest` fails on:

- a query of the practice repository that names neither;
- a JPQL query of another repository that reads practices, except the one that the test names;
- other code that has `FROM Practice` or `JOIN Practice` in a query, or names `Practice.class`. The test does not see each form of a query that code builds itself;
- an inherited read, such as `findAll`, that the test does not name with a reason;
- an association that leads to practices, other than from their versions;
- an enabled Hibernate filter.

`PracticeRepositoryIntegrationTest#shouldLeaveADraftOutOfEveryReadOfPracticesInUse` fails when a read of practices in use returns a draft.

## Update — 2026-12-26: a trial has its own review kind

A trial has kind `TRIAL` and origin `TRIAL`.
The database requires both together.
Counts of reviewed work include only `ITEM` and `SCAN`.
The upgrade converts existing trials and keeps their reports.

This changes the storage rule of the amendment of 2026-12-09.
The server supports trials on one item.
A future trial on a saved case must distinguish its target separately from the review kind.

## Amendment of 2026-12-27: an admin saves, publishes and uses a version

**Status of this amendment:** Accepted (the coordinator, 2026-12-27).

An admin could only make a saved definition current. No record said if a changed check still expects the same.
This amends decision 7 and the approval in the amendment of 2026-12-15.

- **Three steps.** Save stores a version. Publish records that it is ready. Use makes it current. Each step changes all the practices that it names, or none.
- **Use points at the stored version.** It appends no copy. A version that was in use before can come into use again.
  This replaces "Approval of a proposed definition appends a new current version" and "The immutable trial version stays out of history".
- **A changed check needs an answer.** The admin says if it expects the same or something new, and writes a reason. An admin who is unsure chooses new. An answer of "the same" keeps the results current.
- **No trial is mandatory.** An untested version needs a separate confirmation, and the record says that it was not tested.
- **The record stays.** `practice_version_publication` keeps the answer. An erasure removes only the person.

The MCP tools of these steps are in [ADR 0110](0110-a-workspace-admins-mcp-client-configures-practices-through-the-workspace-mcp-endpoint.md#update--2026-12-27-a-client-publishes-and-uses-a-practice-version).

`PracticeChangesIntegrationTest` checks the steps, the refusals and the database guard.

## Update — 2026-12-27: other trials wait in the queue

This changes decision 9 and the update of 2026-11-17.
At most `hephaestus.practices.trials.max-active` trials of a workspace run at once.
Another trial is no longer refused. It waits in the queue until one ends.
A comparison of two versions queues both trials in one transaction.

## Revisit trigger

Revisit when:

- a workspace needs practices from more than one repository;
- Ichnaea gives a validated PASS on practice changes;
- members need to try practices on their own work.

## Sources

- [GitHub Actions, `pull_request_target`](https://docs.github.com/en/actions/writing-workflows/choosing-when-your-workflow-runs/events-that-trigger-workflows#pull_request_target): it "runs in the context of the default branch of the base repository, rather than in the context of the merge commit", so the head of a pull request cannot change the configuration that judges it. Hephaestus reads practices the same way.
- [OWASP LLM01:2025 Prompt Injection](https://genai.owasp.org/llmrisk/llm01-prompt-injection/): "Separate and clearly denote untrusted content". Trial output marks each field that work text can reach.
- [Macroscope check run agents](https://docs.macroscope.com/check-run-agents/configuration): a check is "optional YAML front matter followed by Markdown instructions" in the repository. A practice file takes the same shape, with the closed field set of the definition.

## Update — 2026-12-28: no team projects

Team projects are removed ([#7602](https://github.com/hephaestus-build/Hephaestus/issues/7602)).
No trial runs on a team item or a board.

## Update — 2026-12-28: a trial reads each kind of work

An admin could try a practice only on a pull request, a merge request or an issue.
This replaces the rule on `ReviewCapabilities.triable` in the amendment of 2026-12-22. That field is removed.

- An admin can try a practice on a Slack thread, a document, a file or a repository, and can save each one as a case.
- Hephaestus still refuses captured work, such as a board. It also refuses a practice that reviews the files of a repository.
- A saved thread ends when somebody deletes one of its messages. An edit does not end it, as for a comment.
- The notices of a monitored Slack channel say that an admin can try a practice on a thread.

`PracticeTestOnAnyWorkIntegrationTest` runs a trial, a saved case and a comparison on each kind.
