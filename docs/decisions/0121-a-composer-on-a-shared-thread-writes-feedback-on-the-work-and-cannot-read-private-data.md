# ADR 0121: A composer on a shared thread writes feedback on the work, and it cannot read private data

**Status:** Accepted
**Date:** 2026-11-24
**Authors:** Felix T.J. Dietrich
**Amended by:** [Amendment of 2026-12-06](#amendment-of-2026-12-06-review-validation-precedes-feedback-on-the-work) (accepted, Felix 12-05 call).

**Amended by:** The [amendment of 2026-12-26](0160-a-sealed-review-hands-off-to-the-mentor.md#amendment-of-2026-12-26-a-team-and-a-person-get-feedback-from-different-writers) removes the handoff in decision 1.

**Amended:** 2026-12-28: the composer no longer edits its own comments, so the tool `edit_own` of decision 6 is removed.

**Amended:** 2026-12-27: the checks of decision 7 for required problems, statements and Markdown were never connected, and they are removed. The destination rules and the checks at the send stay.

**Amended by:** [ADR 0160](0160-a-sealed-review-hands-off-to-the-mentor.md) for the cutover steps, and its [amendment of 2026-12-14](0160-a-sealed-review-hands-off-to-the-mentor.md#amendment-of-2026-12-14-the-mentor-is-the-only-producer) for the practice-page copy of decision 11 and for issue reviews. [ADR 0162](0162-a-team-owns-its-growth-record-in-its-workspace.md) for shared Slack channels.

**Amends:** [ADR 0086](0086-a-practice-review-stages-seals-then-composes-and-each-stage-records-why-it-stops.md) decisions 2, 11 and 12. [ADR 0079](0079-one-agent-system.md) § Interactive and proactive work and its update of 2026-11-09 on the review run kinds.

**Builds on:** [ADR 0120](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0120-a-conversation-thread-has-one-inbox-and-runs-one-turn-at-a-time.md) (threads, inbox items and the commit rule), [ADR 0093](0093-members-see-activity-a-workspace-can-publish-its-public-work-and-private-practice-feedback-has-one-reader.md) (private practice feedback has one reader), [ADR 0090](0090-a-review-cites-only-captured-bytes-and-admission-verifies-each-citation-once.md) (citations)

**Relates to:** [ADR 0122](0122-a-copy-on-the-work-that-misses-its-deadline-is-withheld.md) (the copy deadline), [ADR 0123](0123-slack-is-a-channel-into-the-one-conversation.md) (Slack channel threads)

## Context

On main, a `REVIEW_COMPOSE` run composes feedback on the work after the seal, in the review's sandbox ([ADR 0086](0086-a-practice-review-stages-seals-then-composes-and-each-stage-records-why-it-stops.md) decision 11).
Its tools check and publish a package, and it holds no provider token (decision 12).
It has no path for a reply on the work or for a person's command about the copy.

With [ADR 0120](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0120-a-conversation-thread-has-one-inbox-and-runs-one-turn-at-a-time.md), the conversation agent holds the person's private conversation.
A pull request is read by the team.
If one model reads private text and writes where a team reads, any private fact can reach that team.
A prompt in the work can also ask the model to repeat private text.

An output filter on such a writer must catch every leak.
A model-based disclosure check is itself a model that can miss, and its false positives withhold valid feedback.
The real constraint is the input of the writer, not the text of its output.

## Decision drivers

- Feedback earns trust or it is not sent. A teammate never reads a person's private conversation.
- The boundary must be provable by a test, not estimated by an evaluation.
- The person's acts about the work stay possible from the private conversation.
- A reply on the work and a person's command reach the writer through the same inbox as other inputs.

## Considered options

1. **The conversation agent writes on the work, behind output filters.** One model holds the private conversation and writes the public copy. A model-based disclosure check and a short-title check filter its output. Each filter can miss, and a miss is public. False positives withhold valid feedback.
2. **Free-text handoff from the private side.** The conversation agent passes a brief or a plan in its own words to a separate writer. Free text can carry private facts and injected instructions. A closed, typed plan narrows that, but private state still shapes public text and timing.
3. **Keep `REVIEW_COMPOSE` as a separate run.** A reply on the work and a command need their own run kinds and their own order. Composition stays outside the inbox and the commit rule of ADR 0120.
4. **A composer that runs turns on a shared thread and reads only scoped projections (chosen).**

## Decision

Option 4.

1. **The audience rule.** Each thread is private or shared. A turn reads only sources that every reader of its output may read.
   [ADR 0123](0123-slack-is-a-channel-into-the-one-conversation.md) decision 5 states the one exception: the person's Slack grant.
2. **Private threads belong to one account's conversation agent.** The conversation agent never writes on the work. It has no tool that reaches a shared place.
3. **Shared threads belong to the workspace.** A **work place** is the shared thread of one pull request or merge request.
   - In 1.0, an issue gets no work place and no copy on the work. ADR 0124 (proposed in #4866) states the issue scope.
   - Its key is the workspace and the provider target.
   - The seal of the first review with an eligible copy on the work creates it.
   - A Slack channel thread is the other shared kind ([ADR 0123](0123-slack-is-a-channel-into-the-one-conversation.md)).
4. **The composer runs the turns of every shared thread.** On a work place, it reads only scoped projections. Their SQL binds workspace, audience, place kind and canonical place together. The projections are:
   - the eligible set for the work of this place and version.
   - the cited parts of the work.
   - the provider thread of Hephaestus's own copies, with replies and thread states.
   - the inbox items of this thread, and the workspace's practice catalog.
5. **A foreign ID resolves to nothing.** A typed reference resolves only through a composite key with the thread's workspace and place. The composer reads no conversation, practice-page copy, private check or personal record.
6. **The gateway binds each tool to its place kind.** A work place has `check_package`, `publish_package` and `reply_on_work`. A tool returns a staged draft. Admission happens at the commit of ADR 0120.
7. **Four guardrails run on each tool call and again at commit.** They reuse main's validation (`FeedbackGate`, `store.check`, `publication.refusal`).
   1. **Destination rules.** The feedback mode applies, and main's eligibility holds: author only, open, not a draft, no repeat.
   2. **Observation reference validation.** Each cited problem is in the eligible set, and the target's readers can read it. Each outcome or delivery statement matches the facts that the server renders.
   3. **Required problems.** The required Critical and Major problems of the eligible set come first, with their stored labels and statements. A confirmed exclusion changes that set first.
   4. **Markdown sanitization.** Images, raw HTML, comments, tag characters and bidirectional controls are dropped. Mentions are escaped.

   A refusal returns its reason, and the model rewrites once. A second refusal withholds an unpublished copy with that reason. A refused edit leaves the published copy.
8. **A typed command is the only path from a private thread to a shared place.**
   - A command carries IDs and enumerated values only, never a reason or free text.
   - The person confirms it on the item card, after a preview such as "Post 2 problems on PR #412".
   - The confirmation binds to the preview's receipt: operation ID, place, review, head, generation and shown selection.
   - If a fact changed, the server returns a fresh preview and writes nothing. A repeated confirmation writes nothing.
   - The commands are Request a new copy, Exclude, Include again, Withdraw and Post these exact words.
   - Exclude and Include again reverse each other. Withdraw reverses any posted copy.
   - Request a new copy and Post these exact words have no cancel. Withdraw removes the copy that they post.
   - Exclude of a Critical or Major problem needs the workspace policy `allowSevereExclusion`. It is off by default.
   - When the policy is off, the preview refuses that selection and says why.
   - A workspace admin turns the policy on or off in either admin console. Each is the other's reverse.
   - The conversation agent can attach a command control to its message. It never issues a command.
   - The composer sees "post now" or "leave problem p out", never why. A reason stays in a private row.
9. **The composer can answer a reply to its own copy,** in Automatic mode only.
   - The item is open, the head is the reviewed head, and the reply is less than 24 hours old.
   - At most one reply for each turn, and three for each thread and day. It never answers a bot.
   - A person who resolved the thread wins. The composer never edits a copy because of a reply.
10. **Graded work uses no model on the work.** **Graded work** is a workspace mode.
    - In it, a fixed renderer writes every copy on the work from the eligible set.
    - The same guardrails and send checks apply.
    - ADR 0149 (proposed in #4868) decision 5 decides how graded work and a delivery experiment exclude each other.
11. **The practice-page copy.** For results in the eligible set, the practice-page copy is a server projection of the composed copy on the work. It is not a second route of the work-place turn ([ADR 0120](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0120-a-conversation-thread-has-one-inbox-and-runs-one-turn-at-a-time.md) decision 8).
    - The conversation agent writes the practice-page copy for private-only results.
    - Until a copy exists, the page renders the admitted results from rows.
12. **No model-based disclosure check.** The composer has no private input, so isolation tests prove the boundary. They assert workspace, place and audience together, with row-level fixtures. They run on the packaged server as a release gate.
13. **Cutover.** Outside the rollout, main's `REVIEW_COMPOSE` stays the producer until the cutover, with its own lease check.
14. **Our work is a private page.** It shows the person's relationship with Hephaestus, organized around goals: the goals, the check-ins and where help stepped back.
    - Its audience is the account alone, as for a private thread. No staff role reads it.
    - No shared thread writes to it, and nothing on it reaches a shared place except by a typed command.

### What this changes in other ADRs

- [ADR 0086](0086-a-practice-review-stages-seals-then-composes-and-each-stage-records-why-it-stops.md) decision 11 changes. The seal writes an inbox item for the work place. A composer turn on `conversation:<work place id>` composes, not a `REVIEW_COMPOSE` run in the review's sandbox.
- ADR 0086 decision 2 loses the `REVIEW_COMPOSE` run kind after the cutover.
- ADR 0086 decision 12 stays and grows. The tools return staged drafts, and `reply_on_work` joins them.
- ADR 0086 decision 13 stays: one notifying write, and the limits of model calls.
- ADR 0137 (proposed in #4863) decision 10 points here. The `allowSevereExclusion` policy belongs to the Exclude command of decision 8.
- [ADR 0079](0079-one-agent-system.md) § Interactive and proactive work runs `review_compose` in the review's sandbox. So does its update on the review run kinds. The composer now runs in the sandbox of its work place.

## Consequences

- Good: no private text can reach the work through the composer, because the composer never reads it.
- Good: a test proves the boundary. No evaluation of a model filter is needed.
- Good: a reply on the work and a person's command use the same inbox and commit rule as other input.
- Bad: the composer cannot use what the person said privately, also when that would improve the copy.
- Bad: a person who wants a change on the work must confirm a command on the card. A request in the conversation alone changes nothing.
- Bad: two writers describe one review independently. The composer writes for the team, and the conversation agent writes for the person.
  Citation tokens keep the outcomes equal. Nothing keeps the emphasis or the suggested next step consistent.
- Bad: each open pull request with a copy costs one more turn and one more sandbox subject. A warm review sandbox no longer composes.
- Bad: a confirmed Request a new copy cannot be stopped before it posts. Withdraw removes the copy after the post.
- Bad: a bug in a projection's SQL is a leak. The isolation tests and review of each projection carry that risk.

## Confirmation

Not enforced. The implementing issues add the checks below, and review of each implementing pull request catches a missing one. They are:

- The composer isolation tests fail when a private row is visible to a composer turn. They also fail when an ID of another place or workspace resolves. PackagedIsolationTest runs them on the packaged server.
- ComposerTokenContradictionTest fails when a body states an outcome that contradicts its token.
- ExclusionBumpsEligibleSetTest fails when a confirmed exclusion of a Major problem does not change the set and its generation first.
- PreviewDriftTest and RepeatedConfirmationTest fail when a stale or repeated confirmation writes.
- ExclusionRefusedInPreviewTest fails when the preview allows a Major exclusion while `allowSevereExclusion` is off.
- A gateway test fails when a tool of one place kind answers a lease of another place kind.

## Revisit trigger

- The composition eval shows that copies need context that only the private conversation holds.
- A provider exposes reviewer replies that the composer must answer outside Automatic mode.
- An isolation test fails after release.

## Sources

- Simon Willison, [The lethal trifecta for AI agents](https://simonwillison.net/2025/Jun/16/the-lethal-trifecta/), 2025. An agent with private data, untrusted content and external communication can be tricked into "sending it to that attacker". The composer has two of the three and no private data.
- Debenedetti et al., [Defeating Prompt Injections by Design](https://arxiv.org/abs/2503.18813), 2025. CaMeL extracts "the control and data flows from the (trusted) query". Then "the untrusted data … can never impact the program flow". Typed commands with IDs only follow that rule.

## Update — 2026-11-26: the shadow handoff and the cutover gate

Decision 13 keeps `REVIEW_COMPOSE` as the producer until the cutover. The cutover runs in four steps:

1. **Handoff.** The seal of an eligible pull or merge request review writes one work-place handoff in its transaction. The handoff is a scoped copy of the public results and the parts of the work they cite. Its key is the review. It names the producer of the copy on the work, and it never changes.
2. **Shadow.** The work-place composer renders the review on the work from the handoff alone. Its only tool is `check_package`, and it writes nothing. A fixture test compares its sessions and verdicts with `REVIEW_COMPOSE`.
3. **One producer.** The seal of a work place under the rollout records the producer `COMPOSER`. That producer stays with the review through rollout and rollback. `REVIEW_COMPOSE` refuses the review on the work of such a review, so exactly one producer writes. A rollback changes only later seals.
4. **Drain and delete.** Wait until no review with the producer `LEGACY` has an open copy, a leased run or an unsettled readback. Then delete the `REVIEW_COMPOSE` run kind and its composer loop.

Step 3 starts, and a workspace turns its rollout on, only when all of these hold on the packaged server:

- **Isolation.** The isolation tests of the Confirmation pass.
  - They assert workspace, place and audience together, with row-level fixtures.
  - A foreign ID resolves to nothing.
  - A channel lease reaches no work-place tool.
  - The public history read filters the destination before it pages.
- **Fixture parity.** On the fixture set, the composer is no worse than `REVIEW_COMPOSE` for these cases:
  - comments on GitHub and GitLab
  - text bound to an approval and its head
  - the required Critical and Major problems
  - a stale head and a stale source
  - the fixed renderer of graded work
  - the deadline and withholding
  - a quiet correction
  - Withdraw
  - readback after a lost response
- **Private paths.**
  - Issues reach only their private paths. So do Slack and Outline evidence.
  - Both private destinations behave as before.
  - Every feedback mode behaves as before, including On request before and after its release.
- **Completeness.**
  - A copy that misses its deadline leaves the review Complete (ADR 0122).
  - A failed public composition leaves the admitted evidence visible to its owner on the practice page.
- **Custody.**
  - Each review has exactly one producer.
  - Leased legacy attempts drain or reconcile.
  - Provider markers and readback keep their identity.
  - An uncertain write stays blocked until it is resolved.
- **Cost.** Each open pull request costs one more composer turn in the sandbox and the queue. That cost is measured against interactive service (ADR 0147). The first-response time of interactive turns does not regress.
- **Quality.** An Ichnaea composition run of the composer against `REVIEW_COMPOSE` gives no REGRESSION verdict. Ichnaea cannot prove isolation, an effect that happens once, or useful mentoring. The other lines of this gate cover the first two.

## Amendment of 2026-12-06: review validation precedes feedback on the work

**Status of this amendment:** Accepted (Felix, 12-05 call): W3.6, the cutover from Approve first, and W3.4, who validates.

This amendment keeps the audience and work-copy rules in decisions 1 to 8.
Decision 3 keeps issue feedback private. The legacy issue summary differs from that rule. Resolve that difference before changing its producer.

1. **A review can stay in Results.**
   Use a trial from [ADR 0118](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md) for a draft practice. Use internal review to check an active practice without delivery.
   A proposed sub-decision, not accepted with this amendment: a new or changed practice stays internal until its evidence supports delivery. It is optional and not a release gate.
   It would amend ADR 0118 decision 5, which keeps the mode of a changed practice. It conflicts with the [ADR 0118 amendment of 2026-12-07](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md#amendment-of-2026-12-07-a-new-practice-version-and-standing), so that amendment must change first. Request coverage on Results and host reads stays as ADR 0137 states.
   A workspace admin can then enable automatic delivery under [ADR 0137](0137-on-request-is-a-feedback-mode.md).
   The check-only composer can compare outputs in shadow.
   Require human validation for a named practice and version when it serves a stated need.
   State what evidence permits the workspace admin to remove the requirement.
2. **A workspace admin checks the Result or Problem.**
   The admin checks its conclusion and evidence on the admitted review, work version and practice version.
   A Problem decision applies to that Problem. A whole-Result decision covers the Problems in its stated scope.
   If policy permits Problem-level validation, a validated Problem with a sealed basis can proceed while the Result waits.
   A hold on an individual Problem continues to apply. A hold on the whole Result holds each of its Problems, validated or not.
   For a `TEAM` review, the admin must be a current member of the team ([ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md#amendment-of-2026-12-06-ordinary-roles-validate-and-staff-reads-follow-decision-3), item 3).
   A changed version requires a new decision. When the server uses a prior decision, it checks that the person who decided can still validate that item.
   The Results view and a supported host use the same record and command.
   A host validates only with an explicit validate capability. [ADR 0166](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0166-an-editor-host-acts-for-one-team-project-through-a-typed-code-pairing-and-a-team-grant.md) decision 4 grants no such capability today.
   [ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md), amendment of 2026-12-06, defines who can act: a workspace admin who can already read the item.
   Validation checks the finding and its evidence. It never approves the wording of a comment.
   When validation is required, only eligible Results or Problems reach consideration.
3. **The mentor considers eligible findings.**
   [ADR 0160](0160-a-sealed-review-hands-off-to-the-mentor.md) defines the decision to send or stay silent.
   The composition uses only eligible findings and their supporting references.
   It keeps the strength of each finding and the authorized audience.
   An automatic work copy requires current authority.
   The interaction policy of the [ADR 0137 amendment](0137-on-request-is-a-feedback-mode.md#amendment-of-2026-12-06-review-triggers-and-feedback-destinations-have-separate-controls) must also allow a work copy at that destination.
   Where [ADR 0149](0149-a-delivery-experiment-draws-only-unprompted-contact-per-person-and-per-decision.md) applies, the draw at the seal decides an unprompted copy ([ADR 0160](0160-a-sealed-review-hands-off-to-the-mentor.md#amendment-of-2026-12-06-the-mentor-considers-eligible-results-and-problems), item 6).
   Apply the existing rules for graded work.
   Recheck authority and evidence at use and before the first write.
   Keep the delivery key, first-write fence and readback in [ADR 0151](0151-each-external-write-has-one-delivery-key-and-is-read-back-never-retried-blindly.md).
4. **Approve first ends in one cutover.** There is no per-comment wording approval and no compatibility mode.
   - Where a practice needs formal validation, item 2 validates the finding and its evidence. The delivery policy of [ADR 0137](0137-on-request-is-a-feedback-mode.md) stays independent.
   - **Queued drafts.** At the cutover, each unsent **Approve first** draft closes with its own stop reason. None is posted. Its Results and private feedback stay.
   - **Destination settings.** A former **Approve first** scope keeps its Results and its private destinations. Work copies stay off until a workspace admin turns them on. So no automatic post surprises anyone.
   - The approval queue, the approval settings and the instance fallback to **Approve first** are retired with their routes and tests.
   - Past approval decisions stay as history. A write that started keeps its receipt, readback and correction.
   - **On request** keeps work copies and unprompted feedback off. Authorized private answers can still use the requested Results.
5. **The recipient can flag the output.**
   Offer one action that reports a problem, such as **Something's wrong**. Before the person sends it, show who will read it.
   A light **Not helpful** stays private. Keep the two apart only if people understand the difference, and merge them if they do not.
   Record the shown revision and its link to the review. The case owner can record what needs correction.
   A reaction records usefulness. A flag or reaction alone leaves the Result, standing and delivery eligibility as they were.
   Keep existing review and delivery signals. Use closed metric labels and apply the disclosure rules of ADR 0125.
   [ADR 0071](0071-every-user-visible-failure-is-observable.md) governs quality cases.

**Decided.** What a changed practice counts in standing: [ADR 0118](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md#amendment-of-2026-12-07-a-new-practice-version-and-standing), amendment of 2026-12-07.
**Request a new copy** and **Post these exact words** keep the rules of [ADR 0122](0122-a-copy-on-the-work-that-misses-its-deadline-is-withheld.md) under the ADR 0137 policy.

**Current differences.** The instance fallback is **Approve first** and the approval queue is in Hephaestus.
The live approval path has no one-day expiry.
`FeedbackPlaces` derives destinations from the mode. It does not expose a pause for one practice destination.

**Planned checks.**

- An automatic copy requires the interaction policy to allow that destination, and an authorized audience.
- A composed copy that states a finding more strongly than its Result is withheld, also when its citation is valid.
  Where an experiment applies, a decision to withhold blocks the send.
- At the cutover, no unsent **Approve first** draft is posted.
- A decision on a Result or Problem changes eligibility for that scope. Purpose, audience and destination retain their independent checks.
- A former **Approve first** scope cannot release old drafts or open a new work destination through migration alone.
- A flag or reaction leaves standing and eligibility unchanged. Telemetry contains only permitted fields.
- A pause for one destination leaves other authorized destinations available.

The checks cover these six cases.

- A public repository uses the authorized readers of the work.
- A team file does not make a personal Result available to the team.
- An unsupported host refuses the action and preserves its route.
- Stale evidence causes withholding.
- If no workspace admin validates, eligibility waits. The work copy is withheld when its window expires.
- Revoked audience or policy stops the write at the fence.

## Update — 2026-12-09: issue reviews no longer post a public summary

This update resolves the difference that the amendment of 2026-12-06 names. The other sections stay.

LEGACY no longer composes feedback for an issue (`scm.issue`).
A review of an issue stores only its sealed observations, like a review of any item kind that no producer composes for.
Hephaestus posts no summary on a GitHub or GitLab issue, as decision 3 requires.
The Mentor will produce private feedback for an issue.
A summary that Hephaestus already posted on an issue stays on the provider.
Staff can still edit, retract, restore and erase it.

## Update — 2026-12-10: issue reviews keep their private feedback

This update replaces three statements of the update of 2026-12-09.
The other sentences of that update stay.

- LEGACY no longer composes feedback for an issue.
- A review of an issue stores only its sealed observations.
- The Mentor will produce private feedback for an issue.

LEGACY composes the feedback of an issue review (`scm.issue`) again, as it does for a Slack thread or an Outline document.
An issue review gets feedback on the practice page and in conversation.
LEGACY owns this feedback. The seal never gives an issue review to the Mentor.

No release contained the update of 2026-12-09, so no release shipped the gap.
An issue review that sealed while that update ran on `main` or staging keeps its `OBSERVATIONS` pin.
A new review request creates a new review, and its seal pins LEGACY.

Decision 3 still holds. Hephaestus posts no copy on an issue.
The issue declares no summary and no line note, so it supports no copy on the work.
Thus, the composition request of an issue review contains no destination on the work.
Preparation withholds a draft on the work for an issue with `RECIPIENT_UNAVAILABLE`.

## Update — 2026-12-09: Approve first ended at the cutover (C8)

Item 4 of the amendment of 2026-12-06 took effect in one migration, with no compatibility mode.

- A former Approve first scope is now Automatic with its work copy off. It keeps its Results, its practice page feedback and its conversations. Its work copies stay off until an admin turns them on.
- The setting is `work_copy_enabled` on the workspace default, the practice group and the practice. A false value drops only the destination on the work. A practice or a group can only narrow the workspace.
- A draft that was awaiting approval and had no started write closed with the stop reason `APPROVAL_RETIRED`. It was never posted. Its Results and private feedback stay.
- A copy with a started write keeps its receipt, readback and correction. Past approval decisions stay as history.
- The delivery gate records `WORK_COPY_OFF` when the work copy is off.
- The value `APPROVE_FIRST` stays in the stored enums until the clean-up (D1).

## Update — 2026-12-22: the stored modes no longer hold Approve first

The clean-up that the update of 2026-12-09 names is done.
No feedback mode is `APPROVE_FIRST` any more, in the server, in the API or in the database.

- A review practice that sealed under Approve first now stores `AUTOMATIC`. Approve first and Automatic count the same toward a standing, so no standing changes.
- The database refuses the old value in the workspace default, the practice group, the practice and the sealed mode.
- Past approval decisions, the stop reasons of closed drafts and the audit entries keep their old words as history.

## Update — 2026-12-24: the records of approvals and rejections are deleted

This changes the sentences above that keep past approval decisions as history.
Nobody can approve or reject feedback any more, so the records serve no decision.

- The upgrade deletes each `feedback_decision` row with the action `APPROVE` or `REJECT`. The withdrawals and the restorations stay.
- Rejected feedback stays held back by its own state, `REJECTED`. The upgrade first stores this state on unsent feedback whose last record is a rejection. Feedback that newer feedback replaced stays `REPLACED`.
- The review timing still leaves out feedback that an admin approved. It reads the entry `APPROVED` in the checks of the feedback. After the upgrade, only feedback that had a record of an approval has this entry.
- The database, the server and the API no longer know the two actions.
- The delivery states, the stop reasons of closed drafts and the audit entries keep their old words as history.

## Update — 2026-12-25: the commands on the card end, and nobody withdraws or restores feedback by hand

This ends the commands of decision 8: Request a new copy, Exclude, Include again, Withdraw and Post these exact words.
It also ends **Withdraw feedback** and **Restore feedback** for staff.
A command was one more way to correct a comment, beside the mark and the disagreement, and each way had its own rules.

- An incorrect mark on an observation of an operational review takes its comments back. The removal of the mark brings the original words back.
- The person can remove a comment from their work with a disagreement. Nobody can bring that comment back.
- A right observation with wrong words has no staff correction in the app, and neither has a personal review. The way left is a deletion at the provider.
- The withdrawals and the restorations in `feedback_decision` stay, and withdrawn feedback stays hidden. A send that runs during the upgrade ends as before.
- The upgrade ends each open command in `card_command` with the state `ENDED`. The rows stay for the person's export, and nothing writes the table.
- **Retry removal** replaces **Retry withdrawal**. It tries again to take back comments on an incorrect observation, or on feedback that an earlier release withdrew. It says nothing of a removal that the person asked for.

## Update — 2026-12-27: model calls for private feedback

The [update to ADR 0086](0086-a-practice-review-stages-seals-then-composes-and-each-stage-records-why-it-stops.md#update--2026-12-27-model-calls-for-each-person-in-a-review) changes the call limit in decision 13 of that ADR.
Each person has separate private sessions, so private feedback uses only that person's results.
In each attempt, the review on the work and the first person's private sessions share 12 model calls.
Each further person's private sessions share 8 model calls.
