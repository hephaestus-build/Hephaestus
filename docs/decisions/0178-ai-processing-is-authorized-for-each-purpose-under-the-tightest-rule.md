# ADR 0178: AI processing is authorized for each purpose under the tightest rule

**Status:** Accepted
**Date:** 2026-12-05
**Authors:** Felix T.J. Dietrich
**Accepted by:** a coordinator decision of 2026-12-08.

**Basis:** Felix's decisions of 2026-12-07 § 4 state the scope model, the migration, retention and institutional sign-off. They do not state the other rules of this ADR. Felix has not accepted those rules himself.
**Still open:** the amendment of 2026-12-06 stays proposed. The caps, the funding model, payer transfer, the personal allowance and the retention duration stay open for Felix.

**Supersedes:** [ADR 0083](0083-each-purpose-uses-one-governed-model-and-every-call-is-counted.md) decisions 5 and 9–11. R6 keeps the price rules of decision 5. A model needs a declared price and starts disabled. A bound model cannot be repriced to unpriced or deleted.

**Amended by:** the [amendment of 2026-12-06](#amendment-of-2026-12-06-proposed-a-sponsorship-has-a-scope) (proposed: the sponsorship scope and who pays, one Part B input and one R12 declaration). The [amendment of 2026-12-07](#amendment-of-2026-12-07-one-mentor-two-processing-scopes) (accepted, Felix 2026-12-07, voice): one Mentor, two processing scopes, the migration and retention. [ADR 0180](0180-a-workspace-ends-on-one-date-and-its-archive-stays-readable.md) (accepted, Felix 12-05 call) sets the sponsorship period through the amendment of 2026-12-06, which stays proposed. The [amendment of 2026-12-09](#amendment-of-2026-12-09-institutional-reviews-no-latch-and-four-rules-not-to-build) (accepted, a coordinator decision): institutional reviews use the workspace's model, no latch, and four rules not to build. The [amendment of 2026-12-24](#amendment-of-2026-12-24-in-house-limits-team-reviews) (accepted, 2026-12-24): In-house limits team reviews.

## Context

One account-wide AI choice sets the ceiling for all purposes. A workspace can require a choice on join. The call ledger exists, but receipts lack processor, payer, and retention details.
An account with no AI choice is asked to choose before its first personal use (`PersonalAdmissionPolicy`).

## Decision drivers

- Every required task has a path without AI. People can answer a processing question when its purpose and terms are known.
- The server checks who can process the data and who pays. The receipt shows what happened.

## Considered options

| Option                                                                | Cost and outcome                                                                                     |
| --------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------- |
| G1. Ask at sign-up                                                    | One prompt to audit. Later uses can exceed what the person understood. Reject.                       |
| G2. Ask at use only                                                   | The question has context. Without a ceiling, each new use can prompt. Use the timing in G5.          |
| G3. One platform switch                                               | A simple default. It cannot allow Ask and decline reviews. Keep a preference as a ceiling in G5.     |
| G4. Each space decides                                                | Policy fits local needs, but a space could widen a person's choice. Reject.                          |
| G5. Combine a personal ceiling, space rules, and authorization at use | The tightest rule applies. Settings and receipts must make each control clear. Adopt.                |
| G6. Inherit the space's choice                                        | Less setup, but an inherited choice would act as permission. Let the space offer an exception in G5. |

Processing modes are processor classes with no total order.

| Class | Meaning                                                         |
| ----- | --------------------------------------------------------------- |
| PM0   | No AI. Make no model call.                                      |
| PM1   | On-device. Requires a device model and has no payer.            |
| PM2   | Institution-hosted. Name the operating institution.             |
| PM3   | Approved external cloud under Part B terms.                     |
| PM4   | Bring your own provider. The space can refuse PM4 for its data. |

PM1 and personal PM4 are future routes.

## Decision

**R1. Protective ceiling.** At first use, offer a short preference for processor classes and an allowed set per purpose class.
The purpose classes are Ask, reviews of my work, summaries for others, and acting with tools.
The ceiling grants no processing permission. “Not now” leaves PM0.

**R2. Join without AI.** Show where the space policy differs from the person's ceiling. Remove the “choice required” latch.
Joining makes no model call. Every required task has a path without AI.

**R3. Authorize at use.** An Ask request authorizes that use within R4, subject to a question on first use or when terms change. In the personal scope, automatic reviews and digests require a standing permission for that purpose. An institutional review follows the amendment of 2026-12-07.

Ask when the purpose, audience, processor organization or jurisdiction, data category, capability, payer, or retention terms change.
Batch questions for the same change. The person can grant standing permission. A refusal keeps their words and the manual path.

**R4. Intersect the allowed sets.** For the purpose, intersect the space policy, instance catalog, source permissions, and the ceiling of every included subject (personal scope). The amendment of 2026-12-07 defines that scope.
In the personal scope, apply the requester's ceiling as well.

The declared tier supplies the processor class. Include processor classes and named processors in the sets. Require valid authorization within the intersection and an enabled assignment.

**R5. Exceptions.** A space can offer a named exception. Only the person can accept it, and they can see and revoke it.

Only the person's allowed set can expand, for the named purpose, processor, and terms. The approved space, source, and instance limits still apply.
An exception takes effect only after explicit acceptance, including after “Not now”.

**R6. Separate processing, credentials, sponsorship, and model.** Bind the purpose and the named payer at thread start. No classifier picks the payer.
How a payer transfers to another payer stays open for Felix.
Before execution, verify the sponsor's identity and its authorization for the named purpose.

The gates of ADR 0083 then apply at submission, claim and proxy. The proxy holds the upper bound of each call. No money is reserved ahead of that hold.
A paused purse waits under ADR 0147. A refused purse stops with a reason. It never moves to another payer.

The payer can be a personal allowance, an explicit space sponsor, or the person's own provider.

The model binding requires a declared price or a declaration of no metered charge. A new model starts disabled. An enabled model cannot be repriced to unpriced or deleted while a binding uses it. Model governance and call counting follow ADR 0083.

A change to a binding, credential, or payer grants no processing permission. Processing authorization grants no funding. A payer change requires new authorization and a new binding.

**R7. Route changes.** A route change needs both prior authorization and a receipt entry. A change without either is silent and is not allowed.

Before selecting a changed route, verify prior authorization, ask, or stop. A switch from local to cloud or from on-device to another class requires explicit permission.
Record any change in the receipt.
After selection, do not fall back. [ADR 0147](0147-capacity-degrades-gracefully-and-a-question-is-never-refused-for-load.md)

**R8. No eligible route.** Stop, name the reason and the step that can resolve it, and keep the person's words. Human work remains available.

**R9. Receipts.** Build each receipt from the call ledger. Show the purpose, processor organization and jurisdiction, model, payer, retention, audience, and input lineage.
Link each field to its control.

Show “retention not recorded” while the terms are unknown. A route with unknown retention is not allowed for this work, as the [amendment of 2026-12-07](#amendment-of-2026-12-07-one-mentor-two-processing-scopes) says.

**R10. Override.** Each result has an explicit control to reject it or prevent its use. Each automatic purpose has a pause control.

**R11. Revocation.** Keep every existing fence. ADR 0134 checks before each source read, and at frames and commits after a source change. The claim gate and the proxy recheck stay. ADR 0151 keeps the fence before each external write.

A queued run does not start. A running job stops at the next fence.

A write already underway keeps the readback of ADR 0151. Until readback settles, the receipt says that the outcome is uncertain.

Cancel an unsent copy. The receipt gives the outcome and reason, including when a copy was sent before revocation.
[ADR 0134](0134-the-authorization-recheck-runs-at-three-boundaries-with-two-authorization-generations.md) and [ADR 0151](0151-each-external-write-has-one-delivery-key-and-is-read-back-never-retried-blindly.md)

**R12. One server decision contract.** The trust boundary is the data and operations that the Hephaestus server controls.
Apply the same check for the web app, extension, Slack, MCP, hosts, and product-feedback drafting.
Check egress to processors, embedding and retrieval, tool use and actions, and disclosure of derived data. Refuse any operation for which the server cannot verify permission.

Label a browser assistant's own model and on-device inference as outside the boundary. Refuse server release of data to them without verified permission.
Hephaestus receipts cover operations recorded in its own ledger.

**R13. Operator opt-in.** Preview the readers, processor, retention, and payer for one named process. Require confirmation and show a receipt. Provide one step to turn it off.

**R14. Access and language.** Questions and receipts meet WCAG 2.2 and use plain language. Test them with screen readers.

Detailed flows go to a contributor page on AI processing authorization.

## Part B. Institutional and legal inputs

This section is not legal advice. The operator and the institution's data-protection function supply approved processors, organizations, jurisdictions, retention and training terms, and data-processing agreements.
The institution or course owner identifies each required task and its path without AI. The institution supplies notices and their legal basis.

**Open for the institution:** Does use for assessment fall under AI Act Annex III point 3(b)? If the use is high-risk, Article 14 governs human oversight.
[EU AI Act](https://eur-lex.europa.eu/eli/reg/2024/1689)

## Consequences

The rules preserve manual work and give the person a record of what ran. They require processor records and can stop work when a route cannot be verified.

| Current state                                               | Migration                                                                                                                                                           |
| ----------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `ai_choice = NO_AI`                                         | PM0 for every purpose.                                                                                                                                              |
| `ai_choice = IN_HOUSE_ONLY`                                 | PM2 ceiling for previously used reviews and conversation.                                                                                                           |
| `ai_choice = CLOUD`                                         | PM2 and PM3 ceiling for the same purposes, subject to R9.                                                                                                           |
| `ai_choice = null`                                          | No personal processing until the person answers at their first personal use ([amendment of 2026-12-07](#amendment-of-2026-12-07-one-mentor-two-processing-scopes)). |
| `ai_personal_scope_at`                                      | Standing permission for personal Ask within the same reach.                                                                                                         |
| “Choice required” latch                                     | Remove it. A space can offer an exception under R5.                                                                                                                 |
| Workspace assignments                                       | Keep the ADR 0083 model bindings.                                                                                                                                   |
| Host, MCP, support-share, Slack channel, and browser grants | Keep their reach. Declare whether they process a person's content.                                                                                                  |

Give each person one notice and a way to review the mapping. The migration must never widen effective permission.
The table maps personal settings to the personal scope only. It never applies No AI to an authorized institutional review ([amendment of 2026-12-07](#amendment-of-2026-12-07-one-mentor-two-processing-scopes)).

- Use R1–R4 for member choice in ADRs 0046 and 0131. Keep personal funding separate under R6 (ADR 0126 decision 5). Use the change question and receipt for provider disclosure (ADR 0129 decision 12).
- Declare each Slack and browser grant's processing reach (ADRs 0161 and 0170). Ordinary Slack DMs use the workspace rules and omit personal context until the ADR 0161 grant exists.
- Host grants authenticate the team. Keep checks for every subject at review and proxy (ADRs 0166 and 0175).
- MCP scopes declare whether they process a person's content. Aggregate reads process none. `reviews:explain` checks each subject under R4 (ADRs 0172 and 0196).
- Product-feedback drafting uses only the reporter's own report and follows their ceiling. Processing assessment sources follows R1–R5 (ADR 0176 and the open question in Part B).

## Confirmation

Not enforced. The evidence comes from a synthetic rule model (not in the repository).
10 of 10 synthetic invariants pass and 3 mutations are caught.

The payer check (I5) is a helper detached from route selection. Receipts (I6) do not model the model, audience, or input lineage.
Revocation (I7) maps states and gives no evidence about races. The simulation omits standing permissions and has no multi-subject case.

Before acceptance and release, require implementation tests that mirror I1–I8. Test the intersection for multiple subjects across spaces, disabled assignments, and migration without wider permission.
Test sponsor authorization, the per-call hold and refusal across routes, failures without fallback, and receipts from actual ledger fields, including unknown retention.
Exercise revocation races at each existing fence and compare outcomes across clients. Check the path without AI and the scope of each operator opt-in.

## Amendment of 2026-12-06 (proposed): a sponsorship has a scope

**Status of this amendment:** Proposed. R1 to R14 stay.

**R6, the sponsorship scope.**

- A sponsorship names its purposes and the people it covers. It names its period if it has one. Whether it has a period depends on the funding model, whose caps stay open for Felix ([ADR 0180](0180-a-workspace-ends-on-one-date-and-its-archive-stays-readable.md)).
- A workspace can have an end date. The period then ends at that date, unless the sponsor sets an earlier date ([ADR 0180](0180-a-workspace-ends-on-one-date-and-its-archive-stays-readable.md) decision 2). An early stop by the sponsor is not a second lifecycle date of the workspace.
- Without a workspace end date, the sponsor sets the period. A project has no end date of its own ([ADR 0180](0180-a-workspace-ends-on-one-date-and-its-archive-stays-readable.md) decision 1).
- The sponsor sees a total for each purpose.
- A total counts the covered people who used the purpose.
- Each total follows the whole disclosure rule of [ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md) decision 14.
- A total is also withheld when one person made more than a third of its model calls.
  The calls are the ledger rows of [ADR 0083](0083-each-purpose-uses-one-governed-model-and-every-call-is-counted.md) decision 13 that this sponsorship funds.
  They count the same purpose and period as the total.
  A call to a model with no metered charge counts too.
  An open ledger row in the period withholds the total.
  The threshold comes from the dominance rule of [ADR 0153](0153-a-public-page-shows-instance-reach-released-once-each-half-year.md) decision 11. Exactly a third passes.
- The sponsor sees no person's content and no person's use.
- A sponsorship can cover private mentoring about the workspace's work. It gives the sponsor no read of that mentoring.
- **Who pays (Felix, 12-05 call).** A team review uses the project or team budget. Private use charges the person or an explicit sponsorship, never the workspace only because a turn read its sources.
- [ADR 0180](0180-a-workspace-ends-on-one-date-and-its-archive-stays-readable.md) compares the funding models. This ADR chooses none.

**R12, one more declaration.**

- A research export under [ADR 0141](0141-research-datasets-build-on-the-research-module.md) processes no content with a model in Hephaestus.

**Part B, one more input.**

- A study or an institution can require independent approval of a research release. It then names the approver ([ADR 0141](0141-research-datasets-build-on-the-research-module.md)).

**Open (Felix):** the caps, the funding model, payer transfer, and the size of the personal allowance. The retention duration stays open too (ADR 0157).
The [amendment of 2026-12-07](#amendment-of-2026-12-07-one-mentor-two-processing-scopes) decides the null migration and unknown retention.

## Amendment of 2026-12-07: one Mentor, two processing scopes

**Status of this amendment:** Accepted (Felix, 2026-12-07, voice).

1. **One Mentor.** Individual and team mentoring are one Mentor, not two products.
   A Practice Review can run on its own. The Mentor can then use its result to give feedback in the places that the review's audience allows.
2. **Two processing scopes.** The scope, purpose and audience of a run are separate from a person's personal settings. Neither scope grants the other access.
   - **Institutional scope:** a review that an institution authorizes for a course or a team. An example is a review of a team's pull request.
   - **Personal scope:** a person's own mentoring, such as Ask privately.
3. **Institutional reviews.** An authorized course or team review does not need each student to set up personal mentoring before it runs.
   - The institution gives a clear notice before the first review. The notice names the choices that the institution approved. The first review comment is not the notice.
   - The course rule for team AI of [ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md) decides who turns on team AI. A person's personal AI setting governs the personal scope only.
4. **Personal mentoring.**
   - Hephaestus never turns it on silently for an account that has no choice.
   - A valid explicit choice stays, as the migration table maps it.
   - An account with no choice gets no personal processing until the person answers at their first personal use.
5. **Migration.** The migration table applies to the personal scope only. No mapping applies a blanket No AI setting to an authorized institutional review.
6. **Retention.** The operator records the retention terms of a route when they set up the provider, not for each request.
   A route with unknown retention is not allowed for processing a person's or team's work until its terms are recorded. A route with approved terms keeps working.
   The retention duration stays open ([ADR 0157](0157-the-mentor-core-keeps-what-the-person-saves-and-each-answer-shows-what-it-used.md)).
7. **Institutional sign-off.** Hephaestus never infers an institution's approval. The inputs of Part B come from the institution.

- **This replaces these clauses:**
  - R3 and R4 change. The standing permission, the ceiling of every included subject and the requester's ceiling apply in the personal scope. An institutional review uses the institution's authorization and its notice.
  - R9: the open question on an allowance for an existing route with unknown retention.
  - § Consequences: the row for `ai_choice = null` now states the decision.
  - The amendment of 2026-12-06: its open items on the null migration and unknown retention.

**Confirmation of this amendment:** tests before release.

- An institution-authorized team review runs for a student who never chose a personal AI setting, after the notice.
- That student's first personal use asks the question. No personal processing runs before the answer.
- An explicit `NO_AI` choice stops personal processing and does not change the team review.
- A route with unknown retention is refused for every review and personal use. A route with recorded terms is selected.

## Update — 2026-12-09: an AI choice covers a person's own work

**Status of this update:** Accepted (Felix, 2026-12-09). It states what R4 means by "every included subject".
In a team review, the subjects are the developers whose changes it reviews.
The 12-07 amendment still applies to everyone else on the team.
The coordinator decided these two team-review rules on 2026-12-09.

A person's AI choice governs AI processing of their own work as the subject of a review, and the feedback about them.
Their own work is their changes, their items and their messages.
It does not govern the repository files that a review reads as context for someone else's work.
The repository belongs to the team, and an admin connects it.

- **Who is checked.** Capture checks the item's author, assignees, review author and merger.
  For a diff, tree or commit record, it checks the authors, committers and co-authors of the commits.
  It checks thread resolvers and the people that an event review retained.
  It also checks the authors of the comments, threads and replies that a source holds.
  The [update of 2026-12-22](#update--2026-12-22-a-refusal-leaves-out-only-the-persons-words) replaces this rule for GitHub, GitLab and Slack.
- **Not subjects.** Someone who only committed earlier is no subject of a review of another person's change.
- **Erased past authors.** The coordinator decided this on 2026-12-09.
  Erasure removes the person from commit rows and evidence copies.
  It does not rewrite the team's upstream history.
- **Names that remain.** The coordinator decided to accept this on 2026-12-09.
  Feedback can name a past committer, because result admission refuses @-mentions and Slack syntax only.
  The checkout and the mirror keep upstream Git authorship.
- **Rejected: a refusal for each file.** It needs blame for every line, and it hides files that the team owns.
- **Rejected: a refusal for the whole history.** One past contributor would withhold every repository-reading practice for the team.

## Amendment of 2026-12-09: institutional reviews, no latch, and four rules not to build

**Status of this amendment:** Accepted by the coordinator on 2026-12-09.
On that date Felix directed the coordinator to remove privacy measures that went beyond the needs of the law and the product.
Felix has not accepted the text himself.

1. **Institutional reviews use the workspace's model.** In a team workspace, a practice review uses the workspace's review binding. Neither a person's ceiling (In-house only, Cloud) nor a missing AI choice filters that model. Erasure stops a review about that person. An explicit No AI choice also stops that review and all feedback about the person. This rule applies until a review can leave out the person's own words. Then the team review runs without those words and makes no claim about the person. This follows the intent of the amendment of 2026-12-07.
2. **No latch.** The "choice required" setting is deleted, as R2 decides. Joining a workspace and getting its reviews need no AI choice.
3. **Personal scope.** Ask in a workspace and reviews in a personal workspace are the person's own mentoring. Mentor work for one person also belongs to this scope. The person's AI choice limits the models for all three. Without a choice, none of these requests can use a model. _The [ADR 0160 amendment of 2026-12-23](0160-a-sealed-review-hands-off-to-the-mentor.md#amendment-of-2026-12-23-the-mentors-feedback-follows-the-terms-of-the-review) replaces this for mentor work on the review of a team workspace: it follows item 1._
4. **Retention terms are a setup field, never a runtime refusal.** The operator records a route's retention terms when they set up the provider. Setup refuses to save a route without them. The system never refuses a saved route at runtime because of its terms. This replaces the runtime refusal for unknown retention in item 6 and the corresponding confirmation check.
5. **A sponsor sees its totals.** For each purpose and period, the sponsor sees how much it spent and how many calls it funded. This report has no figure for an individual. The proposed amendment of 2026-12-06 included dominance and open-row rules in R6. The coordinator did not adopt those rules.
6. **The Slack DM grant is one toggle** ([ADR 0161](0161-a-verified-slack-dm-can-use-personal-context-with-a-grant.md), amendment of 2026-12-09).

**This amendment replaces the following clauses:**

- R3 and R4 for reviews in a team workspace.
- The "Choice required" latch row in Consequences.
- Item 6 of the amendment of 2026-12-07 and its confirmation check on unknown retention.
- The 2026-12-07 confirmation check that No AI does not change the team review. This exception lasts until a review can leave out the person's words.
- The dominance and open-row bullets of R6 in the proposed amendment of 2026-12-06.

**Confirmation of this amendment:** `MemberAiRoutingAdapterTest` and the review claim integration test fail in each of these cases:

- A team review does not use the workspace's model because a person has no choice.
- A team review does not use the workspace's model because a person's ceiling excludes it. The amendment of 2026-12-24 replaces this case for In-house.
- A person with No AI gets a review.
- A workspace Ask runs for a person with no choice.

## Amendment of 2026-12-10: who is an included subject

**Status of this amendment:** Accepted (coordinator, 2026-12-09).

1. A run includes a person as a subject if it reviews their own work or gives feedback about them.
2. A person whose words a capture only quotes is not an included subject of that result. Examples are a commenter, a reviewer or a merger on another developer's work.
   - Their later **No AI** choice or account block does not close the stored result.
   - Their erasure, or a processing suppression that covers them, closes it.
   - The capture still records their copied identity, so that erasure finds their words.
3. The source check of a work item applies its own rules to the people on that item.

- **This clarifies:** R4 ("the ceiling of every included subject") and § Consequences ("Keep checks for every subject").

**Confirmation of this amendment:** `ResultSourceAuthorizationTest` and `MigratedHistoryReadIntegrationTest`.

## Update — 2026-12-22: a refusal leaves out only the person's words

**Status of this update:** The coordinator decided the rules for shared items (2026-12-09), for completeness and for blocked accounts (2026-12-10).
The rule for claims comes with the implementation.

It applies to GitHub, GitLab and Slack. Outline documents keep the rules of 2026-12-09.

- **Subjects.** Capture asks the AI choice of the subjects, and a subject who refuses withholds the source.
  The subject of an issue or a pull request is its author.
  The subject of a submitted review is its reviewer, not the author of the pull request.
  An event review also retains that person, who stays a subject.
- **The change.** The diff and the tree have more subjects: the pull request's author and the authors, committers and co-authors of its commits.
  When one of them refuses or has a blocked account, capture withholds these two sources and the commit records.
  It also closes a past result that quotes a commit record, or whose practice declares the diff or the tree.
- **What a refusal is.** A person refuses with **No AI**, erasure, account deletion or a conflicting identity link.
  A blocked account closes the person's own work, the changes that they contributed to and the results about them.
  It does not leave out their words in the work of others.
- **Shared items.** On GitHub and GitLab, the **No AI** of a person who is not a subject does not withhold a shared item.
  Capture puts `A message that Hephaestus may not read.` in place of their words.
  The marker names no person, AI choice or account state.
  A review decision keeps its state, without its author and time.
  A review thread keeps its place in the code, its state and its dates.
- **Slack threads.** A thread has no single subject, because a review can be about each author.
  One author with **No AI** has their messages marked, and they are not reviewed.
  The thread is withheld when no author allows AI, or when an author opted out of message use or is erased.
  A blocked account changes nothing in a thread.
  The record keeps the address and the last activity time of the thread, also when they are those of a marked message.
- **Outline documents.** Outline does not say who wrote which words of a document, so capture cannot leave out one person's words.
  One contributor with **No AI** still withholds the document.
- **Completeness.** Left-out words make a source partial with the limitation `WORDS_LEFT_OUT`.
  A source with no other limitation still counts as complete when readiness decides whether a practice can run.
- **Claims.** Admission refuses a citation that quotes the marker.
  Left-out words are a gap for each claim about the whole of a source, and for each problem that says the work lacks something.
  The [update of 2026-12-27](#update--2026-12-27-a-partial-capture-holds-back-no-claim) replaces this sentence.
  The review prompt also says that a marked message is no evidence.
- **Names are not words.** Capture keeps the logins of assignees, the merger and thread resolvers.
  Their AI choice decides nothing.
  Their erasure or a conflicting identity link withholds the source, because no receipt could lead a later erasure to the name.
- **Limit: quotes.** A review reads a refusing person's words when another person quotes them in a comment.
- **Limit: commit records.** A practice that declares only the description can read the commit records that its review captured.
  Its past result closes only when it cites a commit record.
  It stays open when it repeats what a commit message says without a citation.
- **Past results.** A result that quotes a person who is not a subject stays open when that person chooses **No AI** later.
  In a Slack thread, a result about one author stays open when another author chooses **No AI** later.
  Before this update, the source check of the item closed these results to AI.
  AI can read them again now.
- **Conversation.** Comments on a shared item stay team context when a teammate asks Hephaestus about it.
- **Rejected: a refusal of the whole item.** One commenter with **No AI** would withhold every review of the shared work.

**This settles** the condition in item 1 of the amendment of 2026-12-09, "until a review can leave out the person's own words", for GitHub, GitLab and Slack.
A review of the person's own item still does not run, because nothing is left of it without their words.

**Confirmation of this update:** `ScmCaptureConsentTest`, `ScmItemSourceAccessTest`, `ScmItemSourceIntegrationTest`, `ThreadItemSourceIntegrationTest`, `ResultSourceAuthorizationTest` and `ReviewOutputServiceTest`.

## Update — 2026-12-23: a review knows the people of its commits

**Status of this update:** Accepted (coordinator, 2026-12-23). It completes "The change" in the update of 2026-12-22.

A review of a pull request needs the AI choice of each author, committer and co-author of its commits.
If Hephaestus does not know one of these people, nobody can say what that person chose. The review then waits.

- **The range.** The server reads the commits between the pinned base and head from its mirror, before it records the review.
  Database rows are not enough, because a sync can store the commits hours after the pull request.
  A new push has a new head, so its request reads the commits again.
- **Who is known.** A person is known when a commit's own row links them to a user of the provider.
  Without that link, a person is known when exactly one user of the provider owns the email address.
  A link on another stored commit and the address on a profile both show an owner. If they name two users, the person is not known.
  A known user does not need a Hephaestus account.
- **No new link.** The server does not store a person whom it finds only by an address. An author can type any address.
- **Who is no person.** The web committer of GitHub or GitLab is the server. Coding tools are known by a short list of exact addresses in the code.
  A GitHub App is known by the address that GitHub gives it, because GitHub reserves its `[bot]` ending for apps.
  The server never infers a tool from a display name.
  A co-author line without an email address names nobody, as on GitHub.
- **What the reason says.** `COMMIT_AUTHOR_UNKNOWN` names no person and no address, and it is not a refusal of consent.
  For a known person who chose No AI, the update of 2026-12-22 applies.
- **A server without Git mirrors** reads no commit and no diff, so it checks nothing here.
- **Rejected: a wait only for stored commits.** A review could start before the first sync of the commits.
- **Rejected: a refusal that does not wait.** The author can link the address later, and the review must then start by itself.

**Confirmation of this update:** `ScmRangeAuthorsTest`, `ScmItemSourceIntegrationTest`, `ScmItemFetchIntegrationTest` and `ScmEventReviewIntegrationTest`.

## Amendment of 2026-12-24: In-house limits team reviews

**Status of this amendment:** Accepted. The maintainer decided on 24 December 2026 that In-house limits team reviews, and that nothing changes for a person who never chose.
The owner of this change decided the details and the open limit. The maintainer has not accepted these.

A person who chose In-house expects that no outside provider processes the reviews of their work.
The amendment of 2026-12-09 did not keep that expectation in a team workspace.

1. **In-house is a ceiling for team reviews.** A practice review about a person who chose In-house runs only on a model that is declared In-house.
   The model must also be in the In-house slot of **Practice reviews**.
   A model without a declaration is not In-house.
   The mentor's work on the review follows the same rule ([ADR 0160](0160-a-sealed-review-hands-off-to-the-mentor.md#amendment-of-2026-12-23-the-mentors-feedback-follows-the-terms-of-the-review)).
   If the workspace has no ready In-house review model, that person gets no review.
   The choice of the person who wrote the work covers each practice, also a practice about somebody else or about nobody.
   The choice of another person, such as the person who merged the work, covers only the practices about them.
   Hephaestus withholds those practices, as for No AI, and the other practices run.
   More than one person can write a Slack thread. The choice of one writer withholds the thread only if nobody else wrote in it.
2. **Nothing changes for the other choices.** Cloud and a missing choice do not filter the workspace's model. No AI and erasure stop the review.
3. **Who reads the reason.** The person reads that their choice is the cause, and how to change it.
   Admins read the general rule beside the review model, with no name and no number.
   For any other reader, the event, the request and the batch give the same answer as for No AI, because the choice is private ([ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md) decision 1).
   If the workspace has no ready review model, each request, batch and event waits or is refused for that, before anybody's choice.
   The rule covers these answers, and not each trace that a review leaves.
   For example, an admin who assigns an In-house model later can see that reviews of a person start. This tells the admin that the person did not choose No AI.
   A person who chose In-house can ask for a review of a teammate's work, and a person who chose No AI cannot. On a pull request, the reply to such a request is public.
4. **A later change counts.** The claim and each model call of the review check the choice and the model's declaration again.
   They check the people whom the assigned practices are about.
   Each attempt also checks the person who wrote the work against the model of the attempt, before it reads the work.
   A result that a model already returned stays, because a new answer recalls no request.

**Open limit.** This amendment covers the author of the work and the people whom a review is about.
A review of another person's work can still read a commit or a comment of a person who chose In-house, and it uses the workspace's model.
For No AI, the [update of 2026-12-22](#update--2026-12-22-a-refusal-leaves-out-only-the-persons-words) leaves out the comment, and withholds the diff and the tree with the commit.
Capture does not know which model will run, so an equal rule for In-house needs a separate decision.
If no practice of a review is about the author, no model call checks the author's choice.
Then a change during an attempt counts from the next attempt.

**This amendment replaces:** in item 1 of the amendment of 2026-12-09, the rule that In-house does not filter the model, and its confirmation case about a person's ceiling, for In-house.

**Confirmation of this amendment:** `ServingRequestTest`, `MemberAiRoutingAdapterTest`, `MemberAiReadinessAdapterTest` and `ReviewJobPolicyIntegrationTest` fail if a review about a person who chose In-house runs on another model, or if a person without a choice loses the review.
`ReviewEndToEndIntegrationTest` fails if another person's request or the public reply to a comment is different for In-house than for No AI.
`DefaultReviewExecutionHandlerTest` fails if an attempt reads the work of an author whose choice refuses the model of the attempt.

## Update — 2026-12-24: team review or personal help

**Status of this update:** The maintainer decided on 24 December 2026 what a person who never chose gets. The rule in this section puts that into practice.

The people who may read the result decide, not who started the run.

- It is part of a team review if the workspace keeps the result as its record, so that its admins may read it.
  This holds also for a review that one person requests, for a review about one person, and for the trial of a practice.
- The private text that tells one person the result of a team review belongs to that review.
  It uses only what the review already read and that person's earlier results and feedback in the workspace.
- Everything else whose result only one person may read is personal help, whether the person asks for it or Hephaestus starts it.
  The full AI choice of that person applies, and a person who never chose must choose first.
  If it reads shared work of a team, the workspace's switch for AI on that work applies too.

The rules for the people who wrote the source still apply where the source proves who wrote it.
Before each call to the AI, a review checks the AI choice of the people who wrote the work and the comments that it reads.

The work of a team project and its reviews keep the course rule of [ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md): no member's choice stops such a review or selects its model.

## Update — 2026-12-24: a result knows who made its change

**Status of this update:** Accepted (coordinator, 2026-12-24). It completes "The change" in the update of 2026-12-22.

A stored result follows the later **No AI** choice, block or erasure of the people who made the change that it read.
A later In-house choice does not close it.
Two sources name them: the copy record of the result, and the commits that are stored at the time of the read.

- **The mark.** The record tells for each copied person if they made the change of the pull request.
  They made it as an author, a committer or a co-author of a commit in the captured range.
  A commit that was stored for the pull request at the time of the capture counts too, also one that a force push replaced.
  If the capture was not allowed to read the change, it is false for all of them.
  If the change could not be fetched, it can still be true.
  Capture writes it only after the consent check of the change passed.
  A person of copied history or of a later read never gets the mark for this change.
- **One question.** The stored commits and the record answer the same question, and one rule applies to each read that asks the source check.
- **Earlier results.** An earlier record does not tell who made the change, and no upgrade fills it.
  If such a result could read the change, it closes when a stored commit of its pull request has the mark that an erasure removed its text.
  A commit whose text was erased before that mark existed has it only if the upgrade recognized the commit or a later sync set it.
  An erasure also removes such a result when the person is an author or a co-author of a stored commit of the pull request.
  Besides the copy record, it looks only at commits that are linked to the pull request and to a profile of the person, so it can miss an earlier result.
  A result that could not read the change stays.
- **Committers.** A committer made the change for the question of consent.
  For the erasure of an earlier result, a person who only committed is not enough, because Git does not tell whether they wrote something.
  A linked committer counts as the author when the author has the same email but no link.
- **Rejected: a backfill.** The commits that are stored now do not prove which people a past capture read.

**Confirmation of this update:** `ScmCaptureConsentTest`, `ResultSourceAuthorizationTest`, `ScmItemSourceIntegrationTest` and `EvidenceFolderAccountErasureIntegrationTest`.

## Update — 2026-12-27: a partial capture holds back no claim

**Status of this update:** Accepted (coordinator, 2026-12-27). It replaces the second sentence of "Claims" in the update of 2026-12-22.

- **Claims.** A partial capture no longer holds back a claim about the whole of a source, or a problem that says the work lacks something.
  This applies to left-out words and to every other gap.
  A practice that needs the whole source declares it `COMPLETE`.
  A partial capture still withholds that practice, unless left-out words are the only gap.
  A result speaks for what the review read, and the server says beside it what was not read.
  Admission still refuses a citation that quotes the marker.
- **The refusal stays private.** The line beside a result never says that a person refused.
  Left-out words read as an ordinary gap of the same source.
  Beside another gap of that source, they add nothing to the line.

**Confirmation of this update:** `NotReadLineTest` and `ReviewOutputServiceTest`.

## Revisit trigger

Revisit when a device model becomes available, when approved processors have recorded retention terms, or when an institution resolves the assessment question.
Measure comprehension of questions and receipts, missed or unnecessary prompts, and abandonment after refusals against thresholds set before testing.

## Sources

- Article 7(4) informs the path without AI when assessing whether consent is freely given. Article 28(2) informs processor approval and notice of subprocessor changes. [GDPR](https://eur-lex.europa.eu/legal-content/EN/ALL/?uri=CELEX%3A32016R0679)
- Action GV-6.1-007 calls for an inventory of third parties with access to content and a list of approved providers. [NIST AI 600-1](https://doi.org/10.6028/NIST.AI.600-1)
- The study found better recall for privacy notices during app use than in the app store. That supports the timing in R3. [Balebako et al. (2015)](https://www.heinz.cmu.edu/~acquisti/papers/Acquisti_Impact_of_Timing_on_Salience_of_Privacy_Notices.pdf)

## Already priced and declined

- A separate AI choice for each membership repeats the choice in every workspace. [ADR 0083](0083-each-purpose-uses-one-governed-model-and-every-call-is-counted.md#considered-options)

## Update — 2026-12-28: no team projects

Team projects are removed ([#7602](https://github.com/hephaestus-build/Hephaestus/issues/7602)).
No review is the review of a team project, so no course rule for team AI applies. For a board review, the AI choice of the member who asks applies in full.
