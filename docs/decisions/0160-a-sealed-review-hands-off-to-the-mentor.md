# ADR 0160: A sealed review hands off to the mentor

**Status:** Accepted
**Date:** 2026-11-27
**Authors:** Felix T.J. Dietrich
**Amended by:** [Amendment of 2026-12-06](#amendment-of-2026-12-06-the-mentor-considers-eligible-results-and-problems) (accepted, Felix 12-05 call). [Amendment of 2026-12-08](#amendment-of-2026-12-08-the-work-place-producer-decides-through-the-mentor) (accepted, coordinator decision): a `WORK_PLACE` review goes through the mentor's inbox, and the weekly digest is a legacy route.

**Amends:** [ADR 0086](0086-a-practice-review-stages-seals-then-composes-and-each-stage-records-why-it-stops.md): its compose stage, decisions 11 to 14 and the private destinations of decision 16. [ADR 0121](0121-a-composer-on-a-shared-thread-writes-feedback-on-the-work-and-cannot-read-private-data.md): the cutover steps.

**Builds on:** [ADR 0158](0158-the-mentor-orders-commitments-per-person-and-answers-per-request.md) (the mentor runtime), [ADR 0151](0151-each-external-write-has-one-delivery-key-and-is-read-back-never-retried-blindly.md) (delivery identity and readback)

**Relates to:** [ADR 0139](0139-the-contact-policy-decides-whether-hephaestus-may-interrupt-a-person-now.md) (contact)

**Amended by:** [ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md) (proposed) adds a `TEAM` producer for team items and guidance for the `TEAM` audience. [ADR 0167](0167-a-project-has-one-reviews-workflow.md) proposes that the seal chooses the producer by audience.

## Context

ADR 0086 ends every practice review with a compose stage.
The seal continues the run as `REVIEW_COMPOSE`, which writes the copy on the work, a practice-page card and a conversation note.
That stage decides what to say, where to say it, and whether to say anything.
It runs once for each review and keeps nothing between reviews.

Practice Review stays the assessor. It decides what the work shows.
The mentor of ADR 0158 now owns what to say, whether and when to surface it, and the follow-through.
A person needs lasting advice about a practice, not a new card for each review.
A work comment must still reach authors who have no Hephaestus account. Since the [amendment of 2026-12-08](#amendment-of-2026-12-08-the-work-place-producer-decides-through-the-mentor), the mentor decides that comment too.

## Decision drivers

- Exactly one producer writes the feedback of a sealed review, also while a flag changes.
- A work comment never reads private data (ADR 0121).
- Advice is private to its owner and never copies evidence.
- Silence is a valid outcome and is recorded with its reason.
- Every step of the cutover can roll back, and no review gets a second send.

## Considered options

1. **Keep the compose stage and add advice to it.** One run per review would still decide everything, with no memory of earlier advice and no follow-through.
2. **Run the mentor beside `REVIEW_COMPOSE`.** Two producers would write for one review and would need reconciliation in both commit orders.
3. **One producer chosen at seal, and the mentor decides (chosen).**

## Decision

Option 3.

1. **The seal hands off. It never composes.**
   - In the seal transaction, the server stores one producer on the review job: `MENTOR`, `WORK_PLACE` or `LEGACY`.
   - `MENTOR` applies when the workspace setting is MENTOR and the reviewed person is a linked, active, consenting account.
   - `WORK_PLACE` applies in every other case when the setting is MENTOR: an unlinked, inactive or non-consenting author. It also applies when an erasure or a write fence refuses the owner's mailbox insert. The reason is recorded.
   - `LEGACY` keeps `REVIEW_COMPOSE` during the transition only.
   - The choice is made once and never made again. A flag change affects only later seals. A server without the column takes `LEGACY`.
2. **A mentor review is a typed mailbox event.**
   - With `MENTOR`, the seal writes one `REVIEW_SEALED` reference for the reviewed account, with IDs only. It does not continue to `REVIEW_COMPOSE`.
   - The mentor's intake refuses a review whose producer is not `MENTOR`. The [amendment of 2026-12-08](#amendment-of-2026-12-08-the-work-place-producer-decides-through-the-mentor) adds the inbox of a work place for `WORK_PLACE`.
3. **The mentor decides three independent outcomes.** Any combination is valid, including silence.
   - **A fix on the work.** The mentor starts a bounded task: the work-place composer, built from the review's scoped handoff (ADR 0121). It reads public inputs only.
     - The result goes through the existing feedback gate, its approval and its delivery.
     - The delivery keeps its key and readback (ADR 0151).
     - The server, not the model, owns the audience and the approval policy.
     - A handoff that expires before the task starts records silence for this outcome.
   - **Advice on the Practice profile.** See § Advice on the Practice profile.
   - **Contact or silence.** The contact policy decides after authorization, and the default is silence. There are no more per-review conversation notes.
4. **`WORK_PLACE` reviews get only the fix on the work.** They have no advice, no contact and no account-owned rows. So `REVIEW_COMPOSE` can be removed. The [amendment of 2026-12-08](#amendment-of-2026-12-08-the-work-place-producer-decides-through-the-mentor) states what unlinked authors can lose.
   The mentor decides that fix ([amendment of 2026-12-08](#amendment-of-2026-12-08-the-work-place-producer-decides-through-the-mentor)).
5. **What is retired, kept and reused.**

   | Item | Decision |
   | --- | --- |
   | `REVIEW_COMPOSE` as a producer | Retired after the drain |
   | The private practice-page and conversation sessions | Retired |
   | Old practice-page cards | Read-only history. No new card is written |
   | The scoped handoff and the work-place composer | Kept. The composer is the mentor's task on the work |
   | The feedback gate, approval, send queue, text policy, formatter, edit, retract and thread resolver | Kept |

   The [amendment of 2026-12-08](#amendment-of-2026-12-08-the-work-place-producer-decides-through-the-mentor) adds the weekly digest to the retired items.

6. **The transition rolls in five steps.**
   1. Expand: add the producer column, the mailbox kind and the advice table. The mentor's review handler stays dark.
   2. Shadow: on `LEGACY` seals, the handler may run with its effects held. It writes no advice and sends nothing.
   3. Flip one workspace to `MENTOR`. A composition already started finishes under its own keys, and its approvals stay decidable.
   4. Make `MENTOR` the default once the 1.0 gate passes the review journey.
   5. Contract after the drain horizon: remove the `REVIEW_COMPOSE` start and the private sessions.

### Advice on the Practice profile

The record is **advice**: lasting feedback for one developer about one practice.
Practice guidance keeps its meaning: the practice's own text, such as Why it matters.
The product says "Advice from Hephaestus". The code uses `PracticeAdvice`.

1. **One advice entry for each workspace, developer and practice.**
   - The entry is current or retired, and it has a list of revisions.
   - A revision is immutable. It holds the text, the review that caused it and its sources.
   - An update adds a revision. It never changes an earlier revision.
   - The mentor's review handler writes advice. It writes only for a review whose producer is MENTOR.
   - One review writes at most one revision to an entry. A retry with the same content returns the first result.
2. **A revision holds references to evidence, never copies.**
   - The sources of a revision are the observations that the model saw for it.
   - The model never sees earlier advice text. Each revision comes from current evidence only.
   - So the sources name every observation behind the text, and no revision names another revision.
   - A citation is a source that the text relies on. A revision cites at least one observation of its practice.
   - Every source belongs to the same developer and workspace as its entry. Foreign keys enforce this.
   - The citations pass the composition check of `FeedbackGate` for the practice page.
   - That check refuses when feedback is Off, an observation is marked incorrect, or a source changed.
   - Advice needs no admin approval. Approval applies only to feedback on the work.
3. **Update and retire never touch the evidence.**
   - Both operations write only advice rows. Observations, problems, evidence and feedback stay byte-identical.
   - Retire sets the state and a reason: Resolved or No longer applies.
   - The owner can dismiss advice and restore it. A dismissal is separate from the mentor's state.
   - After a dismissal, a new revision must cite a new item that was observed after the dismissal.
   - Each write names the latest revision that its writer saw. The server refuses a write against a newer revision.
4. **The server computes the recurrence claim from rows at read time.**
   - The read counts distinct items among the cited observations that are current and Not met.
   - The view names a count, such as "in 3 pull requests", only for two or more items.
   - One review can give advice. It can never give a pattern.
   - The write refuses text that counts work or uses a fixed list of recurrence words, such as "again".
5. **Advice lasts no longer than its evidence.**
   - Each transaction that deletes an observation first removes the text of each revision with that source.
   - This applies to erasure, source withdrawal and retention.
   - The update reads the sources present at delete time. It also reaches revisions written after an erasure was admitted.
   - A write that uses a deleted observation is refused.
   - Each delete path redacts in an earlier release than any code that can write advice.
   - A stale revision is never shown, exported with text, or given to the model as earlier advice.
   - The read also hides a revision when one of its sources is gone.
   - An older revision never replaces a hidden latest revision.
   - An erasure of the developer deletes their advice, also advice written after the request was previewed.
   - Advice never keeps an observation alive.
6. **Only the owner reads advice.**
   - The developer reads their advice on their own Practice profile. The endpoint takes no person parameter.
   - No admin view, View as user or other member shows advice text.
   - The admin's person-data page shows only a row count for each advice store.
   - The work-place composer, shared work and Slack DM prompts never receive advice.
   - Another person's data export never contains the developer's advice.
   - The developer's own data delivery contains their advice. Only the developer downloads it.
   - The audience is `OWNER`. `TEAM` is a reserved enum value. Every read refuses it, and no write accepts an audience.
7. **Old practice-page cards are read-only history.**
   - Existing cards stay visible with their responses and closure.
   - A review that the mentor handles writes no new card.

### What this changes in other ADRs

- ADR 0086: decisions 1 to 4 replace its compose stage. That is decisions 11 to 14, and the private destinations of decision 16. Staging, sealing and the recorded stop reasons stay.
- ADR 0121: the cutover's producer is `MENTOR` or `WORK_PLACE`, not `COMPOSER`. The work-place composer, its scope and its boundary stay.
- ADR 0061 is already superseded by ADR 0086.

## Consequences

- Good: one producer per review, chosen once, so a flag change never sends twice.
- Good: advice lasts across reviews, and the person sees one entry per practice.
- Good: unlinked authors still get the fix on their work. The mentor decides it, so it can also stay silent ([amendment of 2026-12-08](#amendment-of-2026-12-08-the-work-place-producer-decides-through-the-mentor)).
- Bad: the cutover runs two producers side by side until the legacy reviews drain.
- Bad: the advice table needs its retention, erasure and export.

## Confirmation

Not enforced. The mentor's units RV1 to RV3 add these checks beside the code, and the review of each unit catches a missing one:

- A seal under `LEGACY` makes one `REVIEW_COMPOSE` run and no mailbox event. A seal under `MENTOR` makes one mailbox event and no `REVIEW_COMPOSE` run.
- A flag change between two seals of the same work gives each seal one producer. A replayed seal makes no second event.
- An unlinked author's seal records `WORK_PLACE` with its reason, and writes no account-owned row.
- A composition already started before the flip delivers once under its key. The mentor never acts on that review.
- An update and a retire leave every observation, problem, evidence and feedback row byte-identical.
- Advice from one review shows no recurrence claim. Two items show a count that the read computes from rows.
- An erased source removes the text of every revision with that source.
- A revision written after the erasure was admitted, from evidence that the erasure deletes, is also removed.
- The read for the mentor never returns advice text.
- Retention removes the text of a revision before it deletes the revision's sources.
- A write that cites another developer's observation or an erased observation is refused and writes nothing.
- A write against a newer revision is refused. A retry for the same review writes one revision.
- After an erased citation, the mentor can still revise or retire the entry.
- The developer's erasure deletes advice written after the preview.
- An admin, View as user and another member get no advice text. A `TEAM` read returns nothing.
- Another person's data export contains no advice canary.
- The work-place composer's provider request contains no advice canary.

## Revisit trigger

- A review gets two sends, or none, across a flag change.
- People ask for advice that a team can see.

## Sources

- OpenAI, [Tasks and memory](https://learn.chatgpt.com/docs/dots/tasks-and-memory). A request can start work that finishes later, and the assistant keeps relevant continuity. This gives decision 3's task and the lasting advice.

## Update — 2026-11-27: who counts as consenting for `MENTOR`

Decision 1 gives `MENTOR` to a consenting author. For 1.0 there is no separate mentor consent record. At seal, the author consents when all of these hold:

- the author resolves to a linked, active account
- practice feedback delivery is on for them *Replaced by the [update of 2026-12-10](#update--2026-12-10-comments-on-the-work-do-not-decide-the-mentor).*
- their AI choice is not `NO_AI`
- the person-data write fence admits them, with no processing restriction and no erasure

This is the basis under which `REVIEW_COMPOSE` already writes private practice-page feedback, so private advice does not widen processing.
Contact keeps its own permission through the contact policy.
Personal context in Slack keeps its explicit grant (ADR 0161).
Neither follows from this rule.
If people need an explicit mentor opt-in, a later update adds it through a consent port.

## Update — 2026-11-27: the AI choice must be explicit

The update above admits an author whose AI choice is empty.
Practice feedback delivery is on by default, so a person who never chose anything counts as consenting.
That is not a choice the person made.

For `MENTOR`, the AI choice must now be explicit: it is set, and it is not `NO_AI`.
An author with no AI choice gets `WORK_PLACE`, the same as an author who chose `NO_AI`.
The other three conditions stay. *Replaced by the [update of 2026-12-10](#update--2026-12-10-comments-on-the-work-do-not-decide-the-mentor).*

Staging uses the same rule.
Its synthetic accounts set their AI choice, so the staging proof checks the production rule.

## Amendment of 2026-12-06: the mentor considers eligible Results and Problems

**Status of this amendment:** Accepted (Felix, 12-05 call): W4.2 and the cutover.

This amendment updates decisions 1 to 5. The seal still pins one producer for the review.

1. When a Result or Problem is eligible, send its reference to the inbox of the producer that the seal pinned.
   - The work-place producer receives only references for shared output. A reference reaches personal intake only when the pinned producer is the personal producer.
   - A `TEAM` producer and an observations-only review keep their own destinations ([ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md)).
   - A later validation decision goes to the same pinned producer.
   - The interaction policy of the [ADR 0137 amendment of 2026-12-06](0137-on-request-is-a-feedback-mode.md#amendment-of-2026-12-06-review-triggers-and-feedback-destinations-have-separate-controls) (accepted) is the one owner of eligibility. The same check runs at consideration and again before delivery.
   If the practice requires validation, the decision in [ADR 0121](0121-a-composer-on-a-shared-thread-writes-feedback-on-the-work-and-cannot-read-private-data.md) must apply to the exact admitted reference.
   The reference starts consideration. Delivery requires a separate decision.
2. The mentor can respond, combine compatible references, defer until a bounded time, or stay silent.
   Record the decision and its reason. At use, check the source version, evidence, validation and authority again.
   Close a reference when its source is superseded or withdrawn.
3. Write any intent to send in the transaction that records the decision.
   The intent names the purpose, audience, destination and supporting findings.
   Use a stable key for each effect and keep the provider write keys.
4. Before delivery, check the audience, destination, host capability and current evidence.
   Apply the send and readback rules in [ADR 0151](0151-each-external-write-has-one-delivery-key-and-is-read-back-never-retried-blindly.md).
   Record the result of delivery as withheld, confirmed, partial, failed or unconfirmed. A produced output is not a delivered one.
   A retry never creates a duplicate. A failure shows, and delivery never falls back to another audience.
5. Reuse the work-place scope for work copies. Retire each legacy route in the cutover, after the migration checks prove the same authorized behavior. No legacy route stays beside the new one.
   The same producer keeps the review during a retry or a change to the default producer.
6. **The study draw stays at the seal.** The delivery decision of [ADR 0149](0149-a-delivery-experiment-draws-only-unprompted-contact-per-person-and-per-decision.md) stays in the seal transaction over the sealed Results.
   - A practice that requires validation is not in a delivery experiment. ADR 0149 decision 1 keeps Approve first out for the same reason: a human decision would change the treatment.
   - A decision that includes such a practice is therefore not drawn (ADR 0149 decision 3), and the policy alone decides.
   - A drawn decision keeps its Result set, draw and hold (ADR 0149 decision 6).
   - A composer uses only the references that are eligible when it starts. A validated Problem can proceed while its Result waits (ADR 0121, amendment of 2026-12-06, item 2).

**Planned check.** Replay eligible references to the same decision. Only one effect reaches the send queue.
If the work changes after consideration, keep the intended route and record why delivery stopped.

## Amendment of 2026-12-08: the work-place producer decides through the mentor

**Status of this amendment:** Accepted (coordinator decision of 2026-12-08).
**Basis:** on 2026-12-08, Felix asked that a practice review never sends learner feedback outside the mentor's decision. He also asked for no permanent parallel path.

Decision 4 sends a fix on the work for a `WORK_PLACE` review without a mentor decision. After the drain, that would be a permanent second path to the learner. This amendment removes that path. It updates decisions 1 to 6, and items 1 and 2 of the amendment of 2026-12-06.

1. **The work place has an inbox.** For `WORK_PLACE`, the seal still pins the producer and records the reason.
   An eligible reference goes to the mentor's inbox for that work place. The reference names the workspace and the work place. It names no account.
   - This inbox is one more owner of the mentor mailbox of [ADR 0158](0158-the-mentor-orders-commitments-per-person-and-answers-per-request.md) decision 1. Its key is the workspace and the work place.
   - It holds no personal commitment, so no person's mentor row orders it. A lock keyed by the workspace and the reviewed item orders its decisions, because a decision can combine or defer references from several reviews of that work place. Every review of the work place has that key. The lock adds no store.
   - Each reference keeps its disposition and wake time, as in ADR 0158 decision 1. Its workspace scope, retention and erasure are those of the mailbox.
   - `TEAM` and `OBSERVATIONS` reviews keep their own destinations ([ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md)).
2. **The mentor decides with no personal context.** It has the outcomes of item 2 of the amendment of 2026-12-06: respond with a fix on the work, combine compatible references, defer until a bounded time, or stay silent. It records the decision and its reason.
   - It reads only the review's scoped handoff. That is the same public input that the work-place composer reads ([ADR 0121](0121-a-composer-on-a-shared-thread-writes-feedback-on-the-work-and-cannot-read-private-data.md)).
   - It reads no advice, memory, goal, conversation or AI choice of any account. It writes no account-owned row.
   - Decision 4 stays: no advice and no contact.
3. **A fix on the work follows decision 3.** The mentor starts the work-place composer as its bounded task.
   The result goes through the feedback gate, its approval and its delivery, with the key and readback of [ADR 0151](0151-each-external-write-has-one-delivery-key-and-is-read-back-never-retried-blindly.md).
4. **No direct path.** Nothing starts the work-place composer or writes a work copy for a `WORK_PLACE` review without a recorded mentor decision for that reference.
   If the inbox refuses the reference, the review records the stop reason and sends nothing. It never falls back to a direct composition.
5. **The weekly digest is a legacy route.** It writes a recap outside the mentor's decision. Decision 5 did not name it.
   *The [amendment of 2026-12-09](#amendment-of-2026-12-09-the-weekly-digest-ends-in-one-release) replaces the rest of this item: the digest ends in one release, with no notices.*
   It is retired with the `LEGACY` producer, in step 5 of decision 6. This is a product change for people who turned the digest on.
   - Hephaestus sends a notice as its own message to each person who has the digest on when the notices begin. It uses the person's digest channel: the app, Slack or email. It says that the digest ends and names the weekly reflection.
   - It sends the notice twice, at least one week apart.
   - Once the notices begin, the digest can no longer be turned on. Its setting points to the weekly reflection. Turning the reflection off then no longer restores the digest.
   - Step 5 waits until both notices were sent or recorded as failed. A failed notice does not block step 5.
   - Step 5 is not reversed. The digest does not come back.
   - The person can turn the weekly reflection on or off at any time. After step 5, it is the only weekly contact.
   - No digest subscription becomes a reflection without the person's choice.

**Consequence.** An author with no linked, consenting account no longer gets a work comment by default. The mentor can stay silent. If the inbox refuses the reference or the mentor cannot run, the author gets no comment, and the review records why.

**Confirmation of this amendment:** tests beside the mentor's units.

- A `WORK_PLACE` seal writes one inbox reference for the work place. It writes no account-owned row.
- No work copy of a `WORK_PLACE` review reaches the send queue without a recorded mentor decision for its reference. An architecture test refuses a direct start of the work-place composer from the seal or from admission.
- A canary in an account's advice, memory, goal and conversation is absent from the mentor's work-place decision input and from the composer's provider request.
- A silent decision records its reason and writes nothing on the work.
- A refused inbox reference records the stop reason. No composition starts.
- Each person with the digest on when the notices begin gets two notices, at least one week apart, before step 5. *Replaced by the amendment of 2026-12-09.* A failed notice is recorded. After the notices begin, a request to turn the digest on is refused. After step 5 of decision 6, no digest run is scheduled, and no reflection is turned on without the person's choice.

## Amendment of 2026-12-09: the weekly digest ends in one release

**Status of this amendment:** Accepted (coordinator decision of 2026-12-09).
**Basis:** The maintainer questioned the notice period of item 5 of the amendment of 2026-12-08. That item was a coordinator decision. This amendment replaces it.

1. **The weekly digest is removed in one release.** No notices come first, and step 5 of decision 6 does not wait for them.
   - The release removes the digest schedule, the digest run, its Slack and email transport, its setting and its UI.
   - The release note tells people who had the digest on that it ended. Their feedback stays on each item and on their practice page. Hephaestus will offer agreed weekly check-ins ([ADR 0133](0133-a-check-in-is-an-agreed-contact-with-a-scope.md)) when they ship. It does not point to a weekly reflection, which does not exist yet.
   - Digests that were already written stay in the person's conversation as history. Erasure, export and retention still cover them.
   - A press on the turn-off button of an old Slack digest note answers that the digest has ended. It is never a silent no-op.
   - No digest subscription becomes a check-in without the person's choice.
2. **The hand-off to the mentor stands.** The other items of the amendment of 2026-12-08 do not change.

**Confirmation of this amendment:**

- `WeeklyDigestRetirementMigrationTest`: the migration deletes the digest subscriptions and ends the queued digest work. Finished digests and their messages stay.
- `SlackInteractivityHandlerTest`: a press on an old digest note's turn-off button gets the answer that the digest has ended.

## Update — 2026-12-10: comments on the work do not decide the mentor

**Basis:** coordinator decision of 2026-12-10.

**Comments on your work** controls only the comments on the work that a person authors.
The Practice profile and the conversation get feedback whatever the setting says.
So private advice no longer depends on the setting.

This update replaces two statements of the updates of 2026-11-27:

- In "who counts as consenting for `MENTOR`", the condition "practice feedback delivery is on for them".
- In "the AI choice must be explicit", the sentence "The other three conditions stay". Now two other conditions stay.

At seal, the author now consents when all of these hold:

- the author resolves to a linked, active account
- their AI choice is set, and it is not `NO_AI`
- the person-data write fence admits them, with no processing restriction and no erasure

The same conditions apply each time the mentor acts on the review.
The mentor's fix on the work still goes through the feedback gate (decision 3).
If the author turned off **Comments on your work**, the gate withholds that copy with the reason `DELIVERY_OFF`.
Private pieces that the old rule withheld as `DELIVERY_OFF` stay withheld, and Hephaestus does not send them again.

The reason of the first update of 2026-11-27 still holds.
`REVIEW_COMPOSE` writes private practice-page feedback on the same basis, so private advice does not widen processing.

**Confirmation of this update:**

- `MentorReviewIntakeIntegrationTest`: an author who turned off comments on the work still gets a review request.
- `ReviewToDeliveryContractIntegrationTest`: the seal pins such an author's review to `MENTOR`.
- `FeedbackGateIntegrationTest`: with the setting off, the gate withholds the copy on the work as `DELIVERY_OFF` and admits the private pieces.
