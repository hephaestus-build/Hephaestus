# ADR 0160: A sealed review hands off to the mentor

**Status:** Accepted
**Date:** 2026-11-27
**Authors:** Felix T.J. Dietrich
**Amended by:** [Amendment of 2026-12-29](#amendment-of-2026-12-29-the-mentor-inbox-is-for-boards) (accepted, coordinator decision). [Amendment of 2026-12-06](#amendment-of-2026-12-06-the-mentor-considers-eligible-results-and-problems) (accepted, Felix 12-05 call). [Amendment of 2026-12-08](#amendment-of-2026-12-08-the-work-place-producer-decides-through-the-mentor) (accepted, coordinator decision): a `WORK_PLACE` review goes through the mentor's inbox, and the weekly digest is a legacy route. [Amendment of 2026-12-14](#amendment-of-2026-12-14-the-mentor-is-the-only-producer) (accepted, coordinator decisions): every route goes through the mentor, and `LEGACY` is removed. [Amendment of 2026-12-23](#amendment-of-2026-12-23-the-mentors-feedback-follows-the-terms-of-the-review) (accepted, coordinator and Felix decisions): the mentor's feedback follows the rule of the review for the AI choice and the model. [Amendment of 2026-12-23](#amendment-of-2026-12-23-the-private-feedback-has-a-day) (accepted, coordinator decision): the private feedback of a review can come up to 24 hours after its seal. [Amendment of 2026-12-23](#amendment-of-2026-12-23-the-unused-store-of-personal-advice-is-removed) (accepted, coordinator decision): the unused store of personal advice is removed. [Amendment of 2026-12-24](#amendment-of-2026-12-24-a-text-can-state-the-numbers-of-its-observations) (ended on 2026-12-27): Hephaestus no longer checks the numbers of a feedback text.

**Amends:** [ADR 0086](0086-a-practice-review-stages-seals-then-composes-and-each-stage-records-why-it-stops.md): its compose stage, decisions 11 to 14 and the private destinations of decision 16. [ADR 0121](0121-a-composer-on-a-shared-thread-writes-feedback-on-the-work-and-cannot-read-private-data.md): the cutover steps.

**Builds on:** [ADR 0158](0158-the-mentor-orders-commitments-per-person-and-answers-per-request.md) (the mentor runtime), [ADR 0151](0151-each-external-write-has-one-delivery-key-and-is-read-back-never-retried-blindly.md) (delivery identity and readback)

**Relates to:** [ADR 0139](0139-the-contact-policy-decides-whether-hephaestus-may-interrupt-a-person-now.md) (contact)

**Amended by:** [ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md) (proposed) adds a `TEAM` producer for team items and guidance for the `TEAM` audience. [ADR 0167](0167-a-project-has-one-reviews-workflow.md) decides that the seal chooses the producer by audience.

## Amendment of 2026-12-26: a team and a person get feedback from different writers

This amendment replaces the earlier decisions about the producer of feedback.
The review writes the feedback about a person's work through `REVIEW_COMPOSE`.
It can prepare a comment on the work, feedback on the practice page and a note for a conversation.
The two settings that selected a different writer for some workspaces are removed.
The separate sessions for a comment and a practice page never became the default.
They had their own checks, retries and deadlines. They duplicated the decisions of the review.

For a team review, the mentor takes the team's event and makes one short call for the team discussion.
A question from a team member has priority over the review in the team's slot.
Private questions keep their own route and require the person's AI choice.

Earlier reviews keep their producer and their feedback.
The upgrade waits for unfinished work of `MENTOR` and `WORK_PLACE`.
It removes the input copies in `work_place_handoff`.
Delivery can still send a stored comment or check what the provider received.
See [Upgrade to 1.0](../admin/upgrade-to-1-0.mdx).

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
- Advice never copies evidence.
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
   - **Contact or silence.** The contact policy decides after authorization, and the default is silence. There are no more per-review conversation notes. _Replaced by the [amendment of 2026-12-23](#amendment-of-2026-12-23-one-result-can-become-a-note-for-the-conversation)._
4. **`WORK_PLACE` reviews get only the fix on the work.** They have no advice, no contact and no account-owned rows. So `REVIEW_COMPOSE` can be removed. The [amendment of 2026-12-08](#amendment-of-2026-12-08-the-work-place-producer-decides-through-the-mentor) states what unlinked authors can lose.
   The mentor decides that fix ([amendment of 2026-12-08](#amendment-of-2026-12-08-the-work-place-producer-decides-through-the-mentor)).
5. **What is retired, kept and reused.**

   | Item                                                                                               | Decision                                            |
   | -------------------------------------------------------------------------------------------------- | --------------------------------------------------- |
   | `REVIEW_COMPOSE` as a producer                                                                     | Retired after the drain                             |
   | The private practice-page and conversation sessions                                                | Retired                                             |
   | Old practice-page cards                                                                            | Read-only history. No new card is written           |
   | The scoped handoff and the work-place composer                                                     | Kept. The composer is the mentor's task on the work |
   | The feedback gate, approval, send queue, text policy, formatter, edit, retract and thread resolver | Kept                                                |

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
6. **The owner and the workspace admins read advice** ([ADR 0202](0202-admins-see-what-hephaestus-does-and-only-a-conversation-with-the-mentor-is-private.md) rule 1).
   - The developer reads their advice on their own Practice profile. The endpoint takes no person parameter.
   - No other member reads advice text.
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
- Another member gets no advice text.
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
- practice feedback delivery is on for them _Replaced by the [update of 2026-12-10](#update--2026-12-10-comments-on-the-work-do-not-decide-the-mentor)._
- their AI choice is not `NO_AI`
- the person-data write fence admits them, with no processing restriction and no erasure

This is the basis under which `REVIEW_COMPOSE` already writes private practice-page feedback, so private advice does not widen processing.
Contact keeps its own permission through the contact policy.
Personal context in Slack keeps its explicit grant (ADR 0161).
Neither follows from this rule.
If people need an explicit mentor opt-in, a later update adds it through a consent port.

## Update — 2026-11-27: the AI choice must be explicit

_Replaced by the [amendment of 2026-12-23](#amendment-of-2026-12-23-the-mentors-feedback-follows-the-terms-of-the-review)._

The update above admits an author whose AI choice is empty.
Practice feedback delivery is on by default, so a person who never chose anything counts as consenting.
That is not a choice the person made.

For `MENTOR`, the AI choice must now be explicit: it is set, and it is not `NO_AI`.
An author with no AI choice gets `WORK_PLACE`, the same as an author who chose `NO_AI`.
The other three conditions stay. _Replaced by the [update of 2026-12-10](#update--2026-12-10-comments-on-the-work-do-not-decide-the-mentor)._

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
   _The [amendment of 2026-12-09](#amendment-of-2026-12-09-the-weekly-digest-ends-in-one-release) replaces the rest of this item: the digest ends in one release, with no notices._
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
- Each person with the digest on when the notices begin gets two notices, at least one week apart, before step 5. _Replaced by the amendment of 2026-12-09._ A failed notice is recorded. After the notices begin, a request to turn the digest on is refused. After step 5 of decision 6, no digest run is scheduled, and no reflection is turned on without the person's choice.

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
- their AI choice is set, and it is not `NO_AI` _Replaced by the [amendment of 2026-12-23](#amendment-of-2026-12-23-the-mentors-feedback-follows-the-terms-of-the-review)._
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

## Amendment of 2026-12-14: the mentor is the only producer

**Status of this amendment:** Accepted (coordinator decisions of 2026-12-14).
**Basis:** On 2026-12-14, Felix stated that a review through the old architecture is no proof.
Every practice review and every private conversation must go through the mentor, with the legacy path removed.

The basis decides that the mentor is the only producer and that `LEGACY` is removed.
How to get there is our own decision:

- the rules in item 1 that keep the fix on the work independent of the person's private side, with their exceptions
- the split in item 2 and the routes in item 3, also those that compose nothing
- in item 5, the operator's pause, and that the new default does not widen who can post
- the private feedback in item 6
- the release in item 7 and the migration in item 8

This amendment updates decision 1, decision 5, and decision 6 steps 4 and 5. Item 6 also decides which private destinations the mentor writes.
It changes the condition of step 4: the 1.0 gate proves the review journey through the mentor, not before the default changes.

It also replaces these statements:

- Decision 3: the outcome "Advice on the Practice profile" is deferred. Practice-page feedback takes its place (item 6).
- Decision 5, the row for old practice-page cards: "No new card is written". The mentor writes new practice-page feedback (item 6).
- § Advice on the Practice profile, decision 7: "A review that the mentor handles writes no new card." Cards that `LEGACY` wrote stay as read-only history.
- [ADR 0121](0121-a-composer-on-a-shared-thread-writes-feedback-on-the-work-and-cannot-read-private-data.md) decision 11: the practice-page copy is no projection of the copy on the work (item 6).
- ADR 0121, update of 2026-12-10: "The seal never gives an issue review to the Mentor." Item 3 gives it to `MENTOR`, private only.

1. **Each review keeps one producer.**
   - A review pins one producer and one reason. The seal never sends one review to more than one inbox, and it has no direct composition fallback.
   - **`MENTOR`** means one linked, eligible person. The private feedback and contact are independent decisions of that person's mentor.
     A fix on the work uses only the scoped work-place handoff ([ADR 0121](0121-a-composer-on-a-shared-thread-writes-feedback-on-the-work-and-cannot-read-private-data.md)).
     No account text and no private signal changes whether a fix on the work is proposed, its wording, or its release.
     Information flows only from the shared decision to the personal one.
   - Four accepted rules of the person stay. Each is a choice that the person makes, not a signal that Hephaestus reads from private data:
     - The AI choice stops the processing of the person's own work, so also the fix on it.
     - **Comments on your work** makes the feedback gate withhold the fix (`DELIVERY_OFF`, update of 2026-12-10).
     - A command that the person confirms can change the copy on the work (ADR 0121 decision 8).
     - **Disagree** or **Does not fit my work**, given as an answer to feedback on the work, withholds a later fix for the same problem. An answer to private feedback never does.

     This list is closed. Another exception needs its own amendment.

   - If the person stops qualifying after the seal, the attempt ends without a fix, and the review does not move to `WORK_PLACE`.
   - **`WORK_PLACE`** means the work place's inbox only, with no personal input.
   - **`OBSERVATIONS`** means no composition and no reference to an inbox.
2. **Selection makes one review for each person.**
   - Selection, before the seal, splits the practices that concern different people into separate reviews. Each review about a reviewer, a person who merged or an assignee then concerns one person.
   - A reviewer's practices run as their own review of the pull request review (`scm.pull_request_review`). That review concerns the reviewer.
   - Practices about the person who merged, or about an assignee, run as their own review of the same item. That review concerns that person.
   - A separate review starts only if a selected practice is about that role. A reviewer, a merger or an assignee that no practice concerns gets no review.
   - A person with several roles on one item gets one review. If one of the roles is the author, the rows for the author apply.
   - The qualification rule of decision 1, with its updates of 2026-11-27 and 2026-12-10, applies to the person that each review concerns.
   - This split is in place before `LEGACY` is removed. The split itself takes no feedback away from a reviewer, a merger or an assignee.
3. **Each review has one route.** The first row that matches applies.

   | Review                                                                                                             | Pin                                                                                                                                                                                                       |
   | ------------------------------------------------------------------------------------------------------------------ | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
   | Origin `BACKFILL`                                                                                                  | `OBSERVATIONS` with the reason `BACKFILL`. A backfill never delivers, and no `REVIEW_COMPOSE` run starts for it.                                                                                          |
   | `scm.file`, `scm.repository`, and every scan                                                                       | `OBSERVATIONS`: such a review looks at the state of the project, not at one person's work, so it composes nothing. No `REVIEW_COMPOSE` run starts for it.                                                 |
   | A pull or merge request, about the person who merged or an assignee, who is not an author and who qualifies        | `MENTOR`, private only, as for a reviewer                                                                                                                                                                 |
   | A pull or merge request, about the person who merged or an assignee, who is not an author and who does not qualify | `OBSERVATIONS`                                                                                                                                                                                            |
   | A pull or merge request, about its one author, who qualifies                                                       | `MENTOR`                                                                                                                                                                                                  |
   | Any other pull or merge request: several authors, unknown authorship, or an author who does not qualify            | `WORK_PLACE` with the reason. Such work supports only statements about the work.                                                                                                                          |
   | `scm.issue`, about its author, who qualifies                                                                       | `MENTOR`, private only: no work place and no comment on the issue ([ADR 0124](0124-hephaestus-gives-practice-feedback-with-a-conversation-and-practices-are-the-unit.md) decision 6, ADR 0121 decision 3) |
   | `scm.issue`, about an assignee, who is not the author and who qualifies                                            | `MENTOR`, private only                                                                                                                                                                                    |
   | Any other `scm.issue`: the person that the review concerns is unknown or does not qualify                          | `OBSERVATIONS`                                                                                                                                                                                            |
   | `scm.pull_request_review` whose reviewer qualifies                                                                 | `MENTOR`, private only. A reviewer gets no public feedback in 1.0.                                                                                                                                        |
   | `scm.pull_request_review` whose reviewer does not qualify                                                          | `OBSERVATIONS`                                                                                                                                                                                            |
   | `chat.thread`, `docs.document`                                                                                     | `OBSERVATIONS`: Slack and Outline add no reviewed item kind (ADR 0124 decision 6)                                                                                                                         |
   | Team work                                                                                                          | No change ([ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md))                                                                                                          |
   - A review with the origin `TRIAL` has no route: it never seals, so it pins nothing.
   - Until its route ships, a kind keeps `LEGACY`. Each route ships before step 5.

4. **A private conversation goes to the mentor.** [ADR 0158, amendment of 2026-12-14](0158-the-mentor-orders-commitments-per-person-and-answers-per-request.md#amendment-of-2026-12-14-every-private-conversation-goes-to-the-mentor) owns this rule.
5. **The mentor is the default.** This changes only who composes. It does not widen who can post.
   - The feedback controls (Off, On request, Automatic) and the separate permission to post on the work stay as they are.
   - The workspace setting of decision 1 is `MENTOR` for every workspace. Hephaestus stores no such setting, because step 5 removes the only other value.
   - The list of mentor workspaces (`mentor-workspace-ids`) and the gate flag (`allow-mentor-before-advice-erasure`) are removed.
   - The mentor's review runner is on by default. Its setting `hephaestus.mentor.review.enabled` stays as the operator's pause. A paused runner leaves each reference in the inbox. A handoff that expires during the pause records silence for its fix on the work (decision 3). A reference expires after two hours, so a longer pause also loses the private feedback of that review. _Replaced for a person's review by the [amendment of 2026-12-23](#amendment-of-2026-12-23-the-private-feedback-has-a-day)._ The release note and the runbook say so.
   - A workspace that wants no feedback uses its feedback controls ([ADR 0137](0137-on-request-is-a-feedback-mode.md)). They apply to the mentor as to every producer.
6. **The mentor writes the private feedback.**
   - The practice page keeps its private feedback. The person's mentor writes it after the review, as practice feedback for the practice page.
     A second model call writes it, apart from the call for the fix on the work.
     It reads the person's own results of the review and the person's earlier feedback on the practice page.
     No value from this call reaches the call for the fix on the work.
   - The rules of a practice-page entry stay as they are, with one home that the mentor uses.
     For example, an entry names a pattern only when it is seen across enough items.
   - The conversation gets no automatic note after a review. _Replaced by the [amendment of 2026-12-23](#amendment-of-2026-12-23-one-result-can-become-a-note-for-the-conversation)._ Contact needs an agreement with the person: what it is about, where and when it happens, and how to stop it.
     The person can always ask the mentor about any review.
   - Lasting advice (§ Advice on the Practice profile) is deferred. It needs its own reader and display, and it is not part of this cutover.
   - The default of item 5 ships only in a release where the mentor writes this practice-page feedback.
7. **One release opens the mentor.** It replaces the two release conditions of the producer gate.
   - Before that release, every advice store and every mentor store is in the erasure inventory, and a test proves that erasure cleans each of them.
   - The release is a stopped upgrade: every server stops before the new version starts. So no older server writes a pin or an intake route after the default changes. The release note names the stop.
   - Until step 5, a release that reverts the default writes `LEGACY` pins again for later seals. Before step 5, a pin that is already written never changes.
8. **The contract removes `LEGACY`.**
   - The drain horizon is reached when no release writes a `LEGACY` pin, the copy deadline of the last `LEGACY` seal passed ([ADR 0122](0122-a-copy-on-the-work-that-misses-its-deadline-is-withheld.md)), no `REVIEW_COMPOSE` run is queued, leased or running, no started write of a `LEGACY` copy waits for its readback, and no legacy conversation turn is open ([ADR 0158](0158-the-mentor-orders-commitments-per-person-and-answers-per-request.md#amendment-of-2026-12-14-every-private-conversation-goes-to-the-mentor)).
   - The migration of step 5 checks every condition but the first. If one fails, the migration stops and changes nothing, and the upgrade stops before the server starts. The release note names this.
   - The migration rewrites each stored `LEGACY` pin to `OBSERVATIONS`. The choice of a review is still made once: a later seal of the review takes `OBSERVATIONS` and composes nothing new.
   - The jobs of such a review keep their recorded reasons as history. A reason that only `LEGACY` used becomes `PINNED_BEFORE_MENTOR`.
   - The migration removes `LEGACY` from each check constraint and from each column default, for reviews and for conversation sources. A column that can then hold only one value is dropped.
   - The release removes every `LEGACY` producer value: of the review, of the work-place handoff and of the conversation intake. It also removes the `REVIEW_COMPOSE` start, the legacy composition and its private practice-page and conversation sessions.
   - Feedback that the legacy composition wrote stays as read-only history (decision 7 of § Advice on the Practice profile). Erasure, export and retention still cover it.
   - Step 5 is not reversed. A later release that needs another producer adds one through a new ADR.

**Consequences of this amendment.**

- Good: one path from a sealed review or a private message to a person. The feedback that a person gets never depends on a workspace list or a proof flag.
- Good: a reviewer's Results reach the reviewer's own mentor, not the author's, and each review still has one producer.
- Bad: a review of a file, a repository, a chat thread or a document gives nobody feedback. Its observations stay.
- Bad: an issue author, an assignee, a reviewer or a person who merged gets no feedback without a qualifying account.
- Bad: the conversation no longer gets a note after each review. A person who wants to talk about a review asks the mentor. _Replaced by the [amendment of 2026-12-23](#amendment-of-2026-12-23-one-result-can-become-a-note-for-the-conversation)._
- Bad: one pull request can now have several reviews, one for each person. Each review has its own seal, pin and effect keys ([ADR 0151](0151-each-external-write-has-one-delivery-key-and-is-read-back-never-retried-blindly.md)).

**Confirmation of this amendment:** tests beside each unit.

- With the default configuration, the seal of a pull request whose author qualifies pins `MENTOR`. No property names a workspace.
- Selection of a pull request with author and reviewer practices makes one review of the pull request for the author and one review of the pull request review for the reviewer. Each seal pins one producer and writes at most one reference. A replayed seal writes no reference.
- One test for each row of the route table in item 3. A `MENTOR` review of an issue or of a pull request review starts no work-place composer.
- With the shared inputs held fixed, a change to the person's private history, check-ins or agreed contact changes neither the model request of the fix on the work, nor its result, nor its release. The result includes "no fix".
- A `MENTOR` review of a pull request writes the author's practice-page feedback. With the shared inputs held fixed, a change to the person's private history or to the answer of the practice-page call changes neither the model request of the fix on the work, nor its result, nor its release. The result includes "no fix".
- A person who stops qualifying after the seal gets no fix on the work, and the review's pin stays `MENTOR`.
- A backfill of a pull request whose author qualifies pins `OBSERVATIONS`.
- A practice about the person who merged makes one review for that person. Without such a practice, no review starts for that person.
- With the default configuration, a workspace with posting off gets no post on the work.
- Erasure cleans each advice store and each mentor store. A store that the test does not map fails it.
- After step 5, no seal and no intake can store `LEGACY`, and the database refuses the value. The migration rewrites each stored `LEGACY` pin. It changes nothing while a `REVIEW_COMPOSE` run is open.
- After step 5, no production code starts `REVIEW_COMPOSE`. An architecture test refuses a reference to the legacy composition.

## Update — 2026-12-23: a migration test goes with the upgrade floor

`WeeklyDigestRetirementMigrationTest` was removed with the upgrade floor of 1.0.0-rc.31.
It covered only the one-time conversion that deleted the digest subscriptions and ended the queued digest work. No other decision or confirmation changes.

## Amendment of 2026-12-23: the mentor's feedback follows the terms of the review

**Status of this amendment:** Accepted (coordinator decision of 2026-12-23: people keep the feedback that they get from `REVIEW_COMPOSE`; Felix, 2026-12-24: a person who never chose gets the private result of a review of team work, and nothing else).

`REVIEW_COMPOSE` writes practice feedback for a member who made no AI choice, on the model that the workspace chose for its practice reviews.
The user guide promises both.
The mentor refused a person without a choice. For a person who chose **In-house** or **Cloud**, it used only a model within that choice.
If the workspace had no such model, the person got nothing, also no comment on the work.
A switch to the mentor would thus take feedback away from people who changed nothing.

The old rule gave one reason: a person who never chose anything made no choice.
It named no law and no consent that a person had refused.
[ADR 0178](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md#amendment-of-2026-12-09-institutional-reviews-no-latch-and-four-rules-not-to-build) later decided that the workspace, not the choice of a member, selects the model of a practice review.

1. **Who qualifies.** An account qualifies for `MENTOR` when its AI choice is not `NO_AI`. A missing choice qualifies. The other conditions stay: a linked, active account, a current, visible membership, and a write fence that admits the person.
2. **Which model.** The mentor's work on a review follows the rule of the review. It uses the model of the review itself, and asks the same method for it with the same people.
   - This amendment decides nothing about what **In-house** or **Cloud** permits in a review. [ADR 0178](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md) decides that, for the review and its feedback together. Since its [amendment of 2026-12-24](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md#amendment-of-2026-12-24-in-house-limits-team-reviews), **In-house** permits only a model that is declared In-house.
   - A person who gets no review because of their choice gets no feedback from one.
   - If the workspace changed its assignment after the review, the mentor has no model for that review and writes nothing, as `REVIEW_COMPOSE` does.
3. **No AI stops all of it.** The seal, the intake, each model call and each delivery check the choice again. For a `WORK_PLACE` review, the intake, the call and the commit check the choice of each person that the review is about.
4. **What the request holds.** The mentor's request holds no kind of personal text that the request of `REVIEW_COMPOSE` does not hold.
   - The request for the work holds the work and its public history only.
   - The request for the practice page holds the person's results in this review, their results on the same practices from other work, and their earlier feedback on the practice page. `REVIEW_COMPOSE` reads the same three from the same source, and more. The selection and the size limits are the same: the newest 30 pieces of private feedback, notes for a conversation included, and 32,000 characters for each block.
   - It holds no conversation with Hephaestus, no note for a conversation, no advice, no goal and nothing else that the mentor remembers about the person.
   - `REVIEW_COMPOSE` writes nothing private when a review also has a result about another person, or about nobody. The mentor writes for the author there too, but only on a model within the author's choice. Without a choice, or with a model outside it, the request for the practice page is not built, and no private text goes to a model. The send checks this again, so a choice that the author narrows after the request was built stops it.
     A later kind of personal text in this request needs its own decision about the person's choice.
5. **Where a choice is still necessary.** A review in a personal workspace and the person's own conversations with Hephaestus stay within the person's choice. Without a choice, no model serves them. A question in the discussion of a team review keeps the rule of [ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md). So a person who never chose gets the private result of a review of team work, and nothing else from the mentor: no answer in a conversation of their own, no goal, no plan and no message that Hephaestus starts.

One rule decides the model of the review job and of the mentor's work on it (`MemberAiRoutingAdapter`).
The amendment of ADR 0178 of 2026-12-24, that In-house also limits practice reviews, thus changed both together.

This amendment replaces the update "the AI choice must be explicit" and the condition on the AI choice in the update of 2026-12-10.

**Confirmation of this amendment:**

- `ReviewToDeliveryContractIntegrationTest`: the seal pins `MENTOR` for an author without a choice, and never for an author who chose No AI.
- `MentorReviewIntakeIntegrationTest`: such an author gets a review request. An author who chose No AI gets none.
- `MentorReviewRoutesTest` and `ProxyRequestPolicyTest`: the mentor's work on a review takes the route and the call check of a review job, for the author and for the people of a `WORK_PLACE` review.
- `MentorRequestKindsWithoutAChoiceTest` and `MemberAiRoutingAdapterTest`: without a choice, no other kind of request and no other purpose gets a model. A new kind does not compile there until somebody decides it.
- `ReviewToDeliveryContractIntegrationTest`: marked text in the goal, the memory and the conversation of an author without a choice is not in the request for their practice page. `PracticePageCompositionsAdapterTest`: no note for a conversation is in this request.
- `PracticePageCompositionsAdapterTest`: a review that is also about somebody else reads nothing private when its model is not within the person's choice.
- `MemberAiRoutingAdapterTest`: that route is the workspace's model for a person who chose Cloud or nothing, only an In-house model for In-house, and none for No AI.
- `MentorReviewAiChoiceTest`: with only a Cloud model, a person who chose In-house gets no private text from the mentor, also if they chose it after the review.

## Amendment of 2026-12-23: one result can become a note for the conversation

**Status of this amendment:** Accepted (coordinator decision of 2026-12-23).
**Basis:** People keep what they get today. `REVIEW_COMPOSE` can prepare a note that Hephaestus brings up in a later conversation.
Without it, a person hears nothing private about a practice that only one piece of their work shows, because an entry on the practice page needs a pattern.

1. **The server leaves the note, and no model writes it.** The note is one fixed sentence and the summary of the result, which the review already wrote and the person can read.
2. **A review leaves at most one note.** It is about the first practice that the practice page refuses because only one piece of work shows it. A practice with a pattern belongs on the practice page, so a practice that had a card in the last 14 days gets no note. An unread card counts from its preparation, and a card that the person opened counts from then.
3. **The rules for who gets a note and when stay as they are.** Only the author of the work gets one, in the app, when the feedback controls permit it and Hephaestus can answer them within their own AI choice. A person who never chose gets no note, because nothing but the result of a review goes to them (Felix, 2026-12-24).
   - A new note replaces a note about the same practice that still waits.
   - A note that nobody raised ends after 14 days.
   - Hephaestus raises a note only where it fits an answer. It sends no message on its own, so a note is no contact in the sense of decision 3.
4. **A note does not repeat.** When Hephaestus raised a note about a practice, the next one about it comes at the earliest 14 days after that.
5. **The note stays out of each request for a review.** The server reads which practices had a card or a note, and when. No text of a note goes to the model that writes the practice page.

This amendment replaces the sentences on conversation notes in decision 3, in item 6 of the amendment of 2026-12-14 and in its consequences.

- Bad: a summary that breaks a text rule, for example with a mention, gives no note.

**Confirmation of this amendment:**

- `PracticePageCompositionsAdapterTest`: which result gives a note, and which gives none.
- `FeedbackCompositionContextServiceTest` and `DefaultConversationReadinessQueryTest`: a person whom Hephaestus cannot answer gets no note.
- `FeedbackPreparationReceiptIntegrationTest`: a note after the seal is ready for the conversation and replaces the one that waits.

## Amendment of 2026-12-23: the private feedback has a day

**Status of this amendment:** Accepted (coordinator decision of 2026-12-23).
**Basis:** People keep what they get today. `REVIEW_COMPOSE` could write a practice-page entry for as long as the inputs of the review were kept.
Item 5 of the amendment of 2026-12-14 ended the mentor's request two hours after the seal, so a long pause or outage also lost the private feedback.

1. **A person's review stays open for 24 hours after its seal.** This is the time for which Hephaestus keeps the inputs of the review.
   - A reference that waits in the person's inbox expires after 24 hours, not after two.
   - The practice-page feedback can be written in all of that time, also after a pause.
2. **The comment on the work keeps its deadline of two hours** ([ADR 0122](0122-a-copy-on-the-work-that-misses-its-deadline-is-withheld.md)).
   - After two hours, the mentor gives that comment up. The request records `HANDOFF_EXPIRED` as the outcome for the work, apart from the outcome for the practice page.
3. **A work place's review and a team's review keep two hours.** They have no private feedback.

**Consequence.** A person's request can stay open through an outage for up to 24 hours. A call that cost nothing does not count as a try. A call that reached the AI provider and got no answer counts, because the provider can bill it. A newer review of the same work still replaces it.

**Confirmation of this amendment:**

- `MentorReviewJourneyIntegrationTest`: a review that the mentor takes up three hours after its seal writes the practice page and no comment on the work.
- `MentorReviewIntakeIntegrationTest`: a person's request ends 24 hours after the seal, and a later reference is recorded as `EXPIRED`.
- `MentorReviewCommitIntegrationTest` and `BoardFeedbackCommitIntegrationTest`: a work place's and a team's reference expire after two hours.

## Amendment of 2026-12-23: the unused store of personal advice is removed

The [amendment of 2026-12-14](#amendment-of-2026-12-14-the-mentor-is-the-only-producer) deferred lasting advice on the Practice profile (item 6).
Its tables, writer, reader, erasure and export were already built, but no review wrote advice and no page showed it.
Each later change to erasure had to carry them.

1. **The store of § Advice on the Practice profile is removed.**
   - The migration drops `practice_advice`, `practice_advice_revision`, `practice_advice_source`, `practice_advice_receipt` and `basis_advice_edge`.
   - If one of these tables has a row, the migration stops and changes nothing. Only a person can decide to delete that row.
   - The code, the erasure stores and the two settings under `hephaestus.practices.advice` go with the tables.
2. **The product decision stays.** Advice on the Practice profile is deferred, not refused.
   A later change that builds it starts from § Advice on the Practice profile and creates its own store.
   Its store enters the erasure inventory in the release that creates it, before any code writes to it.
3. **Team guidance is removed** (update of 2026-12-27). An upgrade deletes `team_advice` and its tables with their rows ([#7601](https://github.com/hephaestus-build/Hephaestus/issues/7601)).
4. **The answers in a conversation keep their rules.** A withdrawal of results still redacts the answers that showed feedback based on them.
   The retention of results still keeps those answers.

## Amendment of 2026-12-24: a text can state the numbers of its observations

**Status of this amendment:** Ended on 2026-12-27. Hephaestus no longer checks the numbers of a feedback text. The prompts tell the composer not to count unless the evidence states the number.

The composer gets the observation as the fact that it must tell.
So the feedback must be able to state a number that the observation states, such as "31 files".

**Decision.** The numbers in the summary and the explanation of an observation, and of its problems, count like the numbers in a cited quote.

1. **Only for the text that rests on that observation.** The number of another observation of the same review does not count for it. The cited quotes of the review still count for each of its texts.
2. **Only what can speak there.** A private observation supplies nothing to a text on the work.
3. **Nothing else changes.** A link still needs a cited quote. A number that the composer worked out has no source, so it stays refused. The server verifies only one count, the pieces of work that a card is about.

**Consequence.**

- Good: feedback can say what the observation says.
- Bad: the rule proves only that the feedback has no number without a source. It does not prove that the observation is right.
- Bad: the rule checks each number by itself, not the sentence around it. An observation that has a 3 and a 5 also permits "3 of 5".
- Neutral: the rule does not recognize a score that an observation itself states. The instruction in `feedback-composer.md` forbids a count as a score. The mentor's prompts have no such sentence.

**Confirmation of this amendment:** none, because the rule is removed with its tests.

## Amendment of 2026-12-29: The mentor inbox is for boards

Only a sealed board review enters the mentor inbox. The upgrade removes the unused personal question route and the former work place owner from this inbox. Personal questions use the conversation queue.
