# ADR 0157: The mentor core keeps what the person saves, and each answer shows what it used

**Status:** Accepted
**Date:** 2026-11-26
**Authors:** Felix T.J. Dietrich

**Amended by:** [ADR 0163](0163-the-mentor-builds-a-context-packet-from-current-source-refs.md) (admitted source refs for decision 8), [ADR 0173](0173-hephaestus-claims-that-a-practice-was-applied-only-on-later-work-it-can-see-and-otherwise-asks-waits-or-stays-silent.md) (later work on the goal line, answers under an earlier goal, dated goal follow-ups out of view, and the step-back)

**Amended by:** the [amendment of 2026-12-06](#amendment-of-2026-12-06-the-persons-own-records-outlast-access-to-a-workspace) (accepted, Felix 12-05 call: the person's own records outlast access to a workspace).

**Amended by:** the [update of 2026-12-24](#update--2026-12-24-a-private-answer-uses-the-goal-in-the-workspace-that-the-person-chose) (how a private answer uses the goal, for decision 6).

**Amended by:** the [update of 2026-12-31](#update--2026-12-31-the-profile-replaces-the-one-goal-and-a-question-names-its-work) (the profile replaces the one goal of decision 6, and a question names its work for decision 8).

**Amended by:** the [update of 2027-01-02](#update--2027-01-02-a-goal-counts-where-it-was-written-until-the-person-says-everywhere) (where a goal counts).

**Supersedes:** the held proposal ADR 0156 in [#5222](https://github.com/hephaestus-build/Hephaestus/pull/5222). It never reached main.

**Amends:**

- [ADR 0130](0130-a-practice-has-a-portable-identity-and-growth-counts-independent-pieces-of-work.md) (help steps back only when the person accepts)
- [ADR 0132](0132-personal-records-are-written-by-the-persons-act-or-noted-from-their-own-words.md) (record kinds, the first save path, and how a record reaches a turn)
- [ADR 0133](0133-a-check-in-is-an-agreed-contact-with-a-scope.md) (a due occurrence is a fixed-text notice, and a closed goal pauses its check-ins)

**Builds on:**

- [ADR 0124](0124-hephaestus-gives-practice-feedback-with-a-conversation-and-practices-are-the-unit.md) decision 8 (the five parts of an AI mentor)
- [ADR 0127](0127-every-record-and-route-resolves-to-concrete-readers.md), [ADR 0128](0128-a-derived-record-keeps-its-basis-and-revocation-travels-by-generation.md) and [ADR 0134](0134-the-authorization-recheck-runs-at-three-boundaries-with-two-authorization-generations.md) (readers, basis and fences)
- [ADR 0131](0131-a-person-has-one-conversation-in-each-workspace-and-its-answers-stream.md) decision 16 (**What Hephaestus used**)

**Relates to:** [ADR 0139](0139-the-contact-policy-decides-whether-hephaestus-may-interrupt-a-person-now.md) (contact policy), [ADR 0147](0147-capacity-degrades-gracefully-and-a-question-is-never-refused-for-load.md) (capacity), [ADR 0150](0150-an-outcome-renders-from-rows-as-an-item-card-or-a-citation-token.md) (outcomes render from rows)

## Context

ADR 0124 decision 8 names five parts that make Hephaestus an AI mentor.
They are goals in the person's own words, a memory that the person sees and controls, agreed check-ins, help that fades on evidence, and referral to people.
ADRs 0126 to 0139 designed them. The 1.0 issues that built them closed as not planned.

The held ADR 0156 narrowed the loop to one chosen practice on an owner-only card that no model reads.
Each earlier revision of it let a model read a private fact, and a review found a new copy path each time: answers, tool records, summaries, recall, Slack history and exports.
The cause is one gap: an output does not carry the readers, the current authority and the basis of its inputs.
The privacy track (#5141, #5256, the route-bound context) closes that gap once.

A mentor is also an experience, not only a schema.
Walkthroughs on staging saw answers that took more than a minute, and turns that ended with no useful output.
No ADR says what a person sees in the first conversation, when an answer cannot check something, or how to disagree.

The real constraint is this: build the whole core now, in an order where each part is useful and honest alone, and where no private record reaches a model before its route and basis are proved.

## Decision drivers

- The person's act writes each record. The person sees it, changes it and removes it.
- Nothing claims more than the rows say. This applies to an answer, a state and a list line.
- A private record reaches a model only after the turn records its basis and binds its route.
- The first week is useful also for a person who never saves a goal.
- Help builds skill. Hephaestus hints first when the person wants that, and steps back only when the person agrees.
- Speed and quality are targets that we measure, never promises.

## Considered options

1. **Keep ADR 0156.** One chosen practice and an owner card. It is safe, but it is a form. The goal never shapes help, and each later record kind repeats its guards.
2. **Ship ADRs 0130, 0132 and 0133 as written, with model access at once.** The copy paths that the reviews of #5222 found come back before the basis exists.
3. **One table for each record kind,** such as `goal` and `goal_revisit`. Each kind repeats the owner rule, the export, the erasure and the Slack exclusion.
   ADR 0156 chose this because a generic table had nullable columns for absent kinds. Decision 1 removes that cost: a kind enters with its caller.
4. **One `owned_record` with only the kinds that have a caller, owner-only until the privacy track lands, then model input through typed reads, with a written experience contract (chosen).**

## Decision

Option 4.

1. **One record table.** A personal record is an `owned_record` in the `learning` module ([ADR 0138](0138-domain-modules-own-rows-and-rules-and-agent-modules-host-runs.md)).
   - Each row carries its workspace and its owner account. Every statement binds both ([ADR 0084](0084-every-statement-on-workspace-data-binds-its-workspace.md)).
   - The owner row policy of ADR 0127 covers these tables when it covers the conversation tables.
   - Each change of the words writes a revision with its author kind and the hash of the exact text shown ([ADR 0132](0132-personal-records-are-written-by-the-persons-act-or-noted-from-their-own-words.md) decision 2).
   - A kind enters the schema with its first caller. `GOAL` is the first kind. Each other kind comes with the change that writes it.
2. **A goal is the person's own words.** Its text has 1 to 500 characters. It can link up to three practices that are in use in the workspace.
   - A person has at most three active goals in each workspace. The limit keeps the always-loaded block small (ADR 0132 decision 9).
3. **The person's act writes a record, and each act has its reverse.** The goal follows this table. Code applies it in the transaction of each act, under one lock for the owner. A test covers each row.
   - Every act names the version of the record that the person saw. Every act, a state change too, makes a new version.
   - An act applies only when the version that it names is the current version. Retained history never makes an older version current.
   - Undo is the reverse act on the same path. It is not an act of its own.

   | State | Act or event | Next state |
   | --- | --- | --- |
   | No goal | **Save** | `ACTIVE`. The confirmation shows **Undo**. |
   | Any goal | **Undo** of the save | A **Forget** at the version that the save returned, with all of its effects |
   | `ACTIVE` | **Edit** the text or the practices | `ACTIVE`, with a new revision. The confirmation shows **Undo**. |
   | `ACTIVE` | **Undo** of an edit | An **Edit** back to the earlier words and practices, as a new revision. History is never rewritten. |
   | `CLOSED` | **Edit** | Refused. **Reopen** comes first. |
   | `ACTIVE` | **Close** | `CLOSED`. The goal's check-ins pause. The confirmation shows **Undo**. |
   | `CLOSED` | **Reopen**, or **Undo** of the close | `ACTIVE`. The check-ins that the close paused resume. |
   | Three goals `ACTIVE` | **Save**, **Reopen**, or **Undo** of a close | Refused. The list says to close a goal first. |
   | Any goal | **Forget**, after one confirmation | No goal, decision 6 makes its uses stale, and its check-ins stop. The journal records a deletion fact with the record ID only ([ADR 0140](0140-privacy-facts-go-to-a-journal-and-a-restore-reapplies-them.md)). A ready export of the owner expires. |
   | Any goal | An act that names a version other than the current one | Refused as changed since shown, under the owner lock. The list reloads (ADR 0132 decision 15). |
   | `ACTIVE` with a practice | The practice leaves the workspace practices | The link stays. The line says that the practice is no longer in use. **Edit** removes it. |
   | Any goal | The membership ends | Writes stop, except **Forget** and **Take along** in the leaving window of [ADR 0126](0126-a-person-has-one-relationship-and-a-personal-space.md) decision 6. The goal stays under ADR 0132 decision 10. |
   | Any goal | The leaving window ends under a Closed policy of ADR 0132 decision 10 | No goal, as after **Forget**. A ready export of the owner expires. |
   | Any goal | The account is erased, or the workspace is purged | No goal |

4. **A model never writes a record** (ADR 0132 decision 16). Hephaestus may offer "Save this as a goal?" with the exact words only after decision 6 holds. The save is still the person's act, and it binds the hash of the text that the person saw.
5. **One visible list: What Hephaestus keeps in mind.** It shows the help settings of the account and the records of the workspace.
   - Each line shows its text, its source ("You saved this on 26 November"), and where it can shape answers.
   - "Where it can shape answers" comes from the route policy of decision 6, never from a stored flag. Before decision 6 holds, the line says "Not used in answers".
   - Each line has the actions that its kind allows: **Edit**, **Close**, **Forget**, **Not right** (for noted lines) and **Keep** (for kept-in-mind lines) (ADR 0132 decisions 5 and 6). A help setting has **Reset**.
   - A goal with a linked practice shows the newest counted review of that practice on the person's own work after the save. It renders from the owner's item card read at each view ([ADR 0150](0150-an-outcome-renders-from-rows-as-an-item-card-or-a-citation-token.md)), and it is never stored.
6. **A record reaches a model turn only through a typed server read.**
   - `OwnedRecordReads.readForTurn` in `learning` serves the read. The agent runtime binds the record ID and its revision to the attempt's basis with `ConversationBasis.bind`, as source kind `OWNED_RECORD`, before the bytes leave the server ([ADR 0128](0128-a-derived-record-keeps-its-basis-and-revocation-travels-by-generation.md)).
   - A record never goes into the context folder or its archive. An archive is one conservative input, so a record in it would make every answer depend on every record.
   - The owner's app route reads records. A Slack turn under **Full** reads only the kinds that [ADR 0123](0123-slack-is-a-channel-into-the-one-conversation.md) decision 5 lists. The composer, a review and the digest never read them.
   - Every entry that a turn derives from a record carries the record in its basis. Replay, search, summaries, the digest, Slack and exports apply the route check to that basis.
   - **Forget** and **Not right** make every entry whose basis holds the record stale (ADR 0128). A stale entry stays in the owner's app view. It never reaches a model, Slack or an export again.
   - A stale entry's note names the record kind and the act, such as "This answer used a goal that you forgot" or "This answer used a preference that you marked not right".
   - The scope fence of #5141 stops each running turn that read the record ([ADR 0134](0134-the-authorization-recheck-runs-at-three-boundaries-with-two-authorization-generations.md)).
   - The read stays off until three things hold: the durable basis records the read (#5256), the route comes from the held turn before the first read, and the route check of the fourth rule covers every reader of the ledger.
   - No admin's export holds an entry whose basis holds a record ([ADR 0202](0202-admins-see-what-hephaestus-does-and-only-a-conversation-with-the-mentor-is-private.md) rule 2).
   - The first model input is the help settings, then a goal's linked practices, then a goal's text.
7. **Help settings are a closed set on the account** (ADR 0132 decision 1).
   - The values are answer length, command first, language, form of address and help style.
   - Help style is **Give me a hint first** or **Just tell me**.
   - The person sets them in Settings. Each control is its own reverse, and **Reset** returns the defaults.
   - They hold no free text and no employer content.
   - A turn sets one from the person's own words only after decision 6 holds, as a save with **Undo**.
8. **What Hephaestus used** (ADR 0131 decision 16) sits under each answer. The server renders it from rows. No model writes it. It has four groups, in this order:
   1. **Cited:** the observations, problems and feedback that the answer links, from the link calls that succeeded, with the place in the work.
   2. **Read:** the context documents, the repositories and the practice definitions that the turn opened, and the messages that a search returned.
   3. **Shaped by:** the records and help settings that the turn read, each with its own actions.
   4. **Could not check:** each source that the turn tried to open and could not, with the reason in plain words when the stored result still holds it.

   - Every turn also reads the conversation and the page that the person asked from before it answers. The view says so in one fixed line. It lists earlier messages only when a search returned them.
   - Labels render from current rows at each view. A source that the owner can no longer read shows "No longer available", never its old title.
   - The list shows no tool name, prompt, reasoning, file path, model or internal ID.
   - Until the durable basis records how each source was read (#5277), the server takes **Cited**, **Read** and **Could not check** from the stored tool calls of the answer's turn and the error marks of their results. Then it takes them from `ConversationBasis.sourcesOf`.
   - A stored result can lose its resolved commit and its failure text. So before #5277, a repository shows its name without a commit, and a failure shows without its reason.
   - While the stored calls are the only evidence, the fixed line says that the list shows what Hephaestus opened, not everything that it read.
   - When none of the four groups lists a source, the view says that Hephaestus opened nothing beyond the conversation and the page.
   - An answer whose turn stored no tool calls and no basis says "Hephaestus did not record what this answer used."
9. **A message from Hephaestus says why it exists.** A check-in notice or a requested result carries its reason line and the agreement that allowed it, with that agreement's **Less often** and **Stop this check-in** ([ADR 0131](0131-a-person-has-one-conversation-in-each-workspace-and-its-answers-stream.md) decision 8, [ADR 0133](0133-a-check-in-is-an-agreed-contact-with-a-scope.md) decision 16).
10. **Hephaestus holds or yields on evidence.** When the person says that an answer or feedback is wrong, Hephaestus does these things:
    - It asks for the evidence that the person sees.
    - It says what it is not sure about.
    - It offers the **Disagree** control on the cited observation.

    A conversation alone never changes an observation, a mark or a copy on the work.
    Four records stay distinct on every surface: the observation, the developer's own account, an admin mark and a later review.
11. **A correction is the person's record.** **Correct this** on an answer saves a `CORRECTION` record in the person's words, with **Undo**. It is the second record kind. Under decision 6 it loads right after the goals.
12. **Hephaestus names when a person is the better help.** Examples are a career decision, a conflict with a colleague, a course rule, distress, or a question that the evidence cannot settle.
    - It offers **Prepare a question**. Code fills a draft with the person's own question and links to the item and the cited observation. The person edits it and copies it.
    - Hephaestus never sends the draft, never picks a person to contact, and never contacts anyone.
    - The distress reply stays fixed, with the support resources that the operator set ([Mentoring behaviour](../contributor/mentoring-behaviour.mdx#hard-cases)).
13. **Each state that a person sees has one fixed text from a registry.** No model writes it. Each state maps from one turn status, failure reason or delivery state, and offers a next action:

    | State | When | Next action |
    | --- | --- | --- |
    | Queued | The question is stored and waits for an earlier question or a free slot. A wait for capacity says so. | **Stop** |
    | Not available | The workspace has no ready model, or the member's AI choice is No AI | Who can change it |
    | Could not start | The start wait expired ([ADR 0147](0147-capacity-degrades-gracefully-and-a-question-is-never-refused-for-load.md)) | **Try again** |
    | The model stopped | The model or its provider stopped answering | **Try again**. If it repeats, who can check the model. |
    | Could not finish | The attempts ran out | **Try again** |
    | Could not check | A source did not open, or a capture failed. It is never a claim about the work ([ADR 0124](0124-hephaestus-gives-practice-feedback-with-a-conversation-and-practices-are-the-unit.md) decision 4). | **Try again**, where a retry can help |
    | Could not determine | The observation's outcome is Could not determine | The cited observation |
    | No longer available | Access to a source ended, or its owner erased it. The fence removed the content from the answer. | None. The rest of the conversation stays. |
    | Withheld | A destination policy or a deadline withheld delivery ([ADR 0122](0122-a-copy-on-the-work-that-misses-its-deadline-is-withheld.md)). It is never reported as missing evidence. | The reason, and **Request a new copy** where it applies |
    | Stopped | The person selected **Stop** | None |

    - An unknown reason shows the generic message of the [writing standard](../contributor/simplified-technical-english.mdx#error-messages). It never shows a guess.
14. **Speed has measured targets.**
    - Acknowledgement: the question shows as stored, with its state, within 1 second.
    - First useful output: the first visible unit of the answer within 10 seconds at p95 for a warm turn. A queued state is measured on its own and does not count.
    - Stop settles within its deadline ([ADR 0120](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0120-a-conversation-thread-has-one-inbox-and-runs-one-turn-at-a-time.md) decision 9).
    - The server measures queue wait, first visible unit, final reply and Stop, split by cold and warm start and by background load.
    - These are targets, not a promise to the person. A p95 above target opens a performance issue.
15. **The first conversation answers a real question first.**
    - The header names the workspace. It says that Hephaestus is software and can be wrong, and that only the person reads the conversation in Hephaestus.
    - The empty conversation suggests questions about the person's own items and practices.
    - In the conversation, Hephaestus offers a goal or a check-in only after the person's first useful interaction. That is an answer that the person marked **Helpful**, or a reply on an item card.
    - The rhythm choice at first sign-in stays as ADR 0133 decision 12 says.
    - Each kind of offer shows at most once in 30 days, with **Not now**.
    - The empty and the unavailable states say what will appear and who can fix it.
16. **The first useful week is one release check.** A scripted walk covers these steps:
    - the first answer about real work, with **What Hephaestus used**;
    - the first review result that reaches the person;
    - a disagreement on a wrong detail;
    - a goal saved and undone, then saved;
    - the next work on the goal's practice, shown on the goal's line;
    - an agreed check-in notice, opened.

    Each step has a scenario test ([Mentoring evaluation](../contributor/mentoring-evaluation.mdx#journey-evaluation)).
17. **A due occurrence of an agreed check-in that writes a message is a fixed-text notice.** This amends ADR 0133 decisions 7 and 17.
    - The notice is the occurrence's whole effect: the check-in's title, its reason line, and a link to what it is about. No model writes it.
    - The notice holds no words of a record and no linked practice. A goal follow-up links to the goal's line.
    - A deterministic pre-check decides whether a template has something to say, such as a material change of the active work. With nothing to say, the occurrence is skipped.
    - The model runs only when the person opens the notice, as an ordinary interactive turn on the route where the person opens it.
    - **Check my drafts before review** keeps ADR 0133 decision 11: its occurrence requests the private check as a task, with no notice.
    - The dispositions stay those of ADR 0133 decisions 6 and 9.
    - Templates are data rows. The first one is a dated follow-up on one goal, at a date that the person chooses.
    - A closed goal pauses its check-ins and a reopen resumes them. A forgotten goal stops them.
18. **Help steps back only when the person accepts.** This amends ADR 0130 decisions 9 and 11.
    - After the evidence of ADR 0130 decision 10, Hephaestus offers once, with that evidence, one step back on that practice.
    - A step goes from **Explain** to **Hint**, then **Ask first**, then **Step back** (ADR 0130 decision 9). A help style of **Give me a hint first** starts at **Hint**.
    - Acceptance is an act with **Undo**. It writes the help mode for that practice. A decline keeps the mode until new evidence.
    - A direct request for more help always wins in its turn.
    - A Not met observation after a step-back never lowers help silently. Hephaestus says so and offers to go back.
19. **The mentoring journey is evaluated as one unit:** a first answer, a later attempt, a disagreement, a next step and an agreed follow-up.
    - Scripted cases in CI check the deterministic parts: the state texts, **What Hephaestus used**, and no record in a forbidden destination. The destinations include a check-in notice, a summary and the digest.
    - A blinded human review scores groundedness, usefulness, calibration, agency and contact fit before each release that changes a part of the core.
    - Learning outcomes are studied only with consent ([ADR 0141](0141-research-datasets-build-on-the-research-module.md)).

### What this changes in other ADRs

- ADR 0132 decision 2: a kind enters the schema with its first caller. Decision 11: the first save is the person's act in the list, and the save in the conversation waits for decision 6. Decision 1: a turn sets a help setting only after decision 6. Decision 6: **Forget** and **Not right** make the entries derived from a record stale, as decision 6 above says.
- ADR 0133 decision 7: decision 17 replaces the background turn with a fixed-text notice for a check-in that writes a message. Decision 17: a closed goal pauses its check-ins.
- ADR 0130 decisions 9 and 11: decision 18 makes the step-back an offer that the person accepts.
- ADR 0131 decision 16 stays. Decision 8 above gives its contents.

## Consequences

- Good: every part of the core is useful alone. A goal shows the next work on its practice before any model reads it.
- Good: one record table, one list and one typed read serve every later kind. A new kind adds a value and a caller, not a guard set.
- Good: each answer says what it cited, read and could not check. A person can tell evidence from context.
- Good: a failure has a name and a next step, so a slow or failed turn never looks like a claim about the work.
- Bad: until #5256 and the route proof land, answers do not use the person's goals or help settings. The list says so on each line.
- Bad: three active goals is a limit that some people will hit.
- Bad: the fixed-text notice cannot adapt its words to the week. The person must open it to get a written answer.
- Bad: the latency targets can fail on a small host. We measure first and promise nothing.
- Bad: every answer reads every active goal once decision 6 holds. One **Forget** then makes every answer since the save stale. The answers stay readable to the person, but Hephaestus no longer reads them, so the conversation loses that context.
- Bad: a check-in notice cannot name the goal's words. The person opens the goal's line or the notice to see them.

## Confirmation

Not enforced. Each implementing pull request adds its checks, and its review catches a missing one. They are:

- OwnedRecordStateTableTest has one case for each row of decision 3.
- OwnedRecordOwnerOnlyTest fails when another member, a workspace admin, an instance admin, a user view or an elevation reads a record or learns that it exists. It covers one owner in two workspaces.
- OwnedRecordPersonDataTest fails when the owner's export leaves out a record, or holds another account's record. It also fails when an operator preview, export or erasure receipt holds a record row or count, or an erasure or replay leaves one.
- An architecture rule fails when a class outside `learning` reads the record rows. Another fails when a run kind reads a record before decision 6 opens the typed read.
- AnswerUsedViewTest fails when **What Hephaestus used** shows a tool name, a file path or an old title of a source that the owner can no longer read. It also fails when it leaves out a cited row or a failed read.
- TurnStateTextTest fails when a state of decision 13 has no fixed text, or two states share one.
- HelpSettingsTest fails when a help setting accepts a value outside its closed set, or **Reset** leaves a value.
- StaleDerivedEntryTest fails when an entry whose basis holds a forgotten record reaches replay, search, a summary, the digest, Slack or an export.
- CheckInNoticeTextTest fails when a check-in notice holds the words of a record or a linked practice.
- The conversation latency meters of decision 14 have a registration test.
- The journey scenarios of decision 16 run in the release check.

## Revisit trigger

- People ask for more than three active goals in one workspace.
- People open fewer than a third of their check-in notices over four weeks.
- The p95 of the first useful output stays above 10 seconds after a performance fix.
- An evaluation case shows a record in a destination that decision 6 forbids.

## Sources

- Nielsen, [Response times: the 3 important limits](https://www.nngroup.com/articles/response-times-3-important-limits/), Nielsen Norman Group, 1993. One second keeps the flow of thought, and ten seconds is the limit of attention without feedback. Decision 14 takes its two targets from these limits.
- Bastani et al., [Generative AI without guardrails can harm learning](https://doi.org/10.1073/pnas.2422633122), PNAS, 2025. Students with an answer-giving tutor did better while assisted and worse afterwards. Decisions 7 and 18 keep the hint first when the person wants it, and step back only by agreement.
- Google PAIR, [Explainability + Trust](https://pair.withgoogle.com/chapter/explainability-trust/), People + AI Guidebook. It advises to show the data sources that a result used, so that people calibrate their trust. Decision 8 follows it.

## Already priced and declined

These options of the held ADR 0156 ([#5222](https://github.com/hephaestus-build/Hephaestus/blob/e86554063efdc09e1788226f7f7525bfc34bf639/docs/decisions/0156-a-developer-keeps-one-learning-goal-and-hephaestus-revisits-it-on-their-next-work.md#considered-options)) stay declined:

- **A goal that the model writes from the conversation** (its option 3). Other people's text can plant a goal. Decision 4 keeps the person's act.
- **A free-text goal that the model reads before the basis exists** (its option 4). Each review found a new copy path. Decision 6 waits for the basis.
- **A turn that knows the chosen practice before the route proof** (its option 5). Slack history and the staff export carried it. Decision 6 waits for the route proof.
- **A model turn at the check-in time** (its option 6). It costs a call when nothing changed. Decision 17 uses a fixed-text notice.

ADR 0156's own choice is declined too: one chosen practice on a card that no model ever reads. It does not let a goal shape help.

## Update — 2026-11-27: A personal goal belongs to the account

This update amends [ADR 0126](0126-a-person-has-one-relationship-and-a-personal-space.md) and [ADR 0131](0131-a-person-has-one-conversation-in-each-workspace-and-its-answers-stream.md) for personal goals.

A person can save one current personal goal before joining a project.
The app saves, edits and forgets it under the PostgreSQL owner policy and its current revision.
A project still owns its requirements, assessments and practice evidence.
The saved goal has no workspace practice link.
This replaces the workspace and practice-link requirements in decisions 1 and 2 for personal goals.
An earlier workspace record keeps its original custody.

Forget clears the words and records the goal ID in the privacy journal.
The row keeps the ID and revision so a retry can confirm the same deletion.
A restore applies that exact journal fact.
The owner export reads the current goal under its source lock.
Changing the goal expires an earlier ready export.

Decision 6's typed read and basis gates apply before a personal goal reaches a model.
An admitted app route can read the owner's goal. A default Slack route excludes it.
ADR 0161 defines the separate grant and admission checks that can allow a verified one-to-one Slack DM to use it.
The shared composer, review and digest have no goal capability.

The 1.0 release walk-through saves and forgets a goal before the person connects a project.
It checks owner access, exact journal replay, export withdrawal, and a separate personal-goal canary for a default and a granted DM.

## Update — 2026-11-28: One goal for each account, and a project only scopes its practice links

The update of 2026-11-27 moved the personal goal to the account, but decisions 1 to 3 still describe workspace rows.
This update states the rules that the merged code follows (`mentor/memory/PersonalGoal.java`, `mentor/memory/PersonalGoals.java`).
For a personal goal, it replaces decision 1, decision 2's limit and decision 3's table.

- **The goal is not an `owned_record`.** It is one `personal_goal` row, which the Mentor module keeps. The row keeps the current words and a revision number. It keeps no older words, no author kind and no hash of the text shown. Decision 1 still applies to the record kinds that come later.
- **The account owns the goal.** The `personal_goal` row has the owner account, and no workspace or project owns it. Its access boundary is the PostgreSQL owner policy.
- **A person has one current goal.** The limit of three active goals in each workspace does not apply. Its text has 1 to 500 characters.
- **A project only scopes practice links.** A goal has no practice link now. A link comes with its first caller. It is then a separate row that names the goal and a practice that one of the person's projects uses. The link row binds its workspace (ADR 0084). A project decides which practices a goal can link. It never owns, reads or deletes the goal.
- **Close, Reopen and goal check-ins come with their first caller.** That change adds their rows to the table below.

| State | Act or event | Next state |
| --- | --- | --- |
| No goal | **Save** | A goal with a new revision. The confirmation shows **Undo**. |
| A goal | **Undo** of the save | A **Forget** at the revision that the save returned |
| A goal | **Edit** the text | The same goal with a new revision. The confirmation shows **Undo**. |
| A goal | **Undo** of an edit | An **Edit** back to the earlier words, as a new revision |
| A goal | **Forget**, after a recent sign-in | No goal. The words are cleared, and the row keeps the goal ID and revision, so a retry confirms the same deletion. The journal records a deletion fact with the goal ID only. New answers do not use the goal. |
| Any | An act that names a revision other than the current one | Refused as changed since shown, under the owner lock. A retry of the same **Forget** is the one exception, until the next **Save**. |
| Any | The account is not active, or its erasure has started | **Save**, **Edit** and **Forget** are refused |
| A goal with a link | The practice leaves the project's practices | The goal and the link stay. The line says that the practice is no longer in use. **Edit** removes it. |
| A goal | The membership in a project ends | The goal stays. That project's links stop showing. |
| A goal | The workspace is purged | The goal stays. That workspace's links are deleted with it. |
| A goal | The account is erased | No goal, and no link |

Each change of the words, and each **Forget**, expires a ready export of the owner.

Decision 5's list shows the goal in each workspace, next to the account's help settings.
Decision 6 applies, with one other name: the basis holds the goal as source kind `GOAL`, not `OWNED_RECORD`.
The [update of 2026-12-24](#update--2026-12-24-a-private-answer-uses-the-goal-in-the-workspace-that-the-person-chose) says how a turn reads it.

In § Consequences, "three active goals" reads "one goal". In § Revisit trigger, the first line reads "People ask for more than one goal".
In § Confirmation, the state table test covers the rows above, and the owner-only test covers one account that is a member of two workspaces.

## Amendment of 2026-12-06: the person's own records outlast access to a workspace

**Status of this amendment:** Accepted (Felix, 12-05 call): V1 and C3.

- **The account owns them (V1).** A person's goals, chosen next steps and personal mentoring history belong to the account. A project and the account are views of one history ([ADR 0132](0132-personal-records-are-written-by-the-persons-act-or-noted-from-their-own-words.md), amendment of 2026-12-05). The shipped personal goal already lives with the account (update of 2026-11-28).
- **This amends [ADR 0132](0132-personal-records-are-written-by-the-persons-act-or-noted-from-their-own-words.md) decisions 2 and 10.** A person-authored record has no home workspace. Leaving a workspace under a Closed policy no longer deletes it.
- **They stay when access ends.** Leaving a workspace, the end of a workspace ([ADR 0180](0180-a-workspace-ends-on-one-date-and-its-archive-stays-readable.md)) and a removal do not delete them.
- **Slack-provided content is the exception.** It leaves when Slack access ends ([ADR 0123](0123-slack-is-a-channel-into-the-one-conversation.md), amendment of 2026-12-06).
- **What stays (C3).** The conversation, independent guidance, and a confirmed AI-assisted goal that stands on its own stay. [ADR 0129](0129-learning-travels-as-the-persons-own-words-to-authorized-workspaces.md), amendment of 2026-12-05, owns the rule.
- **No evidence is copied.** A record keeps the person's words. It refers to workspace records only by a link.
- **A link checks access.** The link checks the reader's access each time it renders. Without access it shows "Source unavailable", and new answers do not use the source.
- **The leaving window of [ADR 0126](0126-a-person-has-one-relationship-and-a-personal-space.md) decision 6 is retired.** Nothing needs a transfer, and the conversation stays with the account.
- **Retention.** A person's own records stay until the person deletes them or the account is erased.

**Open (Felix):** whether an operator can still set a maximum retention of at least three years for own records (ADR 0132 decision 10).

## Update — 2026-12-24: The distress reply is fixed only for clear English words in Slack

Decision 12 says that the distress reply stays fixed, with the support resources that the operator set.
That holds in a Slack direct message with clear English words.

In every other case the model answers.
Its instructions hold the reply, in English and in German, with crisis lines and the emergency number.
It does not give the support resources of the operator.
[Mentoring behaviour](../contributor/mentoring-behaviour.mdx#hard-cases) has the rule.

## Update — 2026-12-24: A private answer uses the goal in the workspace that the person chose

A turn in the app now reads the goal (`mentor/conversation/host/TurnGoal.java`).
This update states the rules, and changes decision 6 for the goal.

- **One workspace.** The person chooses the workspace whose private answers use the goal, or no workspace. The goal row names it. The account still owns the goal, so the row has no reference that a purge follows.
  - A turn of another workspace reads no goal. The goal is the person's words, and each workspace has its own model and its own provider.
  - A goal from before this update names no workspace. No turn reads it until the person saves it again, because the person wrote it when the page said that no answer uses it.
  - After the workspace is purged, or the person leaves it, no turn reads the goal. The page then shows that no answer uses it. A person who joins the workspace again finds their choice there again, unless they saved the goal since then.
  - The choice counts only for the words that the person saved with it. The goal row keeps the revision of that save. So the words that a previous release saves during an upgrade or after a rollback reach no model.
- **The situation gives the words.** The situation is the message that the server renders for each turn and never stores. The goal never goes into the context folder, its archive or the ledger.
- **The basis holds the goal ID** as source kind `GOAL`. **What Hephaestus used** then lists the goal under each answer whose turn read it.
- **The handoff reads the goal again.** A **Save**, an **Edit** or a **Forget** during the build makes the loop ask for its context again. After the handoff, the running turn finishes with the words that it received. The scope fence of decision 6 does not stop it.
- **Earlier answers stay.** After an **Edit** or a **Forget**, an answer that used the goal stays in the conversation. This replaces the rule of decision 6 that such an entry is stale and never reaches a model again, and the last rule of [ADR 0173](0173-hephaestus-claims-that-a-practice-was-applied-only-on-later-work-it-can-see-and-otherwise-asks-waits-or-stays-silent.md) decision 4.
  - An answer can repeat words of the goal, and a later turn in the app can read that answer. The page says so. The person can delete the message or the conversation.
  - The situation of each turn says which goal is in use, or that none is. So an earlier answer does not supply the current goal.
  - **What Hephaestus used** shows "A goal that you have since forgotten" under such an answer after a **Forget**.
- **No other reader.** A review, the digest, an answer to a team and a Slack turn read no goal. With **No AI**, no turn starts, so no model receives the goal.

`PersonalGoalReadersArchitectureTest` fails when another class reads the words.
`ConversationTurnControllerIntegrationTest` covers a goal of another workspace, a goal with no workspace, an edit, a **Forget** and a change during the build.
`SlackTurnReadsNoAppEntryIntegrationTest` covers Slack, with and without the personal context grant.

## Update — 2026-12-31: The profile replaces the one goal, and a question names its work

- **A profile of rows.** The learning goals, the feedback preferences and the person's own note are rows of the account (`mentor/memory/MentorProfiles.java`). They have no workspace. The Mentor of each workspace reads them, so the choice of one workspace in the update of 2026-12-24 ends.
- **No personal goal and no check-in.** The tables `personal_goal` and `mentor_check_in` end with their routes and their export fields. The upgrade copies the words of a goal to the profile. It deletes the saved check-ins.
- **Only the feedback preferences in Slack.** An answer in a Slack direct message gets no goal, no note and nothing that was said in the app. The owner of a Slack workspace can export direct messages. The app reads what was said in Slack. `runtime/test/session-door.ts` covers this.
- **A question names work, not a page.** It carries the address of the item and of the part, and no name of a page. **What Hephaestus used** therefore has no line about the page. The question shows the work that it is about.

## Update — 2027-01-01: A feedback preference also shapes what Hephaestus writes on shared work

A person says in private how they want feedback. A comment on their work follows it too.

- **Who.** The shared session of an item gets the preferences of the author, of each person whom its feedback plan names, and of each person who wrote to Hephaestus there. The person must be a current member with a linked account of the tool. The AI choice of the person must allow the model of the session. `feedback_preferences_on_item` and `SessionProfile.java` check this.
- **What.** It gets the words of the preference, and the practice that they are about. It gets no goal, no note and nothing of a private conversation. The preference changes how Hephaestus says something, never whether.
- **No copy.** Java gives the words for each request to the model. The session does not write them to its transcript, so a change or a deletion counts from the next request. The instructions of the session forbid it to mention a preference. `runtime/test/session-preferences.ts` covers this.

## Update — 2027-01-02: A goal counts where it was written until the person says everywhere

- **The workspace of a goal.** A goal keeps the workspace where it was written. Only the Mentor of that workspace reads it. This ends the rule of the update of 2026-12-31 that the Mentor of each workspace reads every goal. A goal is the person's words, and each workspace has its own model and its own provider.
- **Everywhere is the person's act.** The person can let a goal count in every workspace, and can take that back. The Mentor cannot do this. A goal from the page of the account has no workspace, so it counts nowhere until the person says everywhere.
- **A goal with an outcome stays in its workspace**, because the outcome belongs to it.
- **The preferences and the note do not change.** The Mentor of each workspace reads them.

The goals are in the module `plans`. `GoalsIntegrationTest` covers these rules.
