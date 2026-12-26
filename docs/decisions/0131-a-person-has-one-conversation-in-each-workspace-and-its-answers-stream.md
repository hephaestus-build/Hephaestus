# ADR 0131: A person has one conversation in each workspace, and its answers stream

**Status:** Accepted
**Date:** 2026-11-24
**Authors:** Felix T.J. Dietrich

**Supersedes:** [ADR 0082](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0082-a-developer-has-one-heph-conversation-and-its-ledger-is-hephs-memory.md)

**Amended by:** [ADR 0157](0157-the-mentor-core-keeps-what-the-person-saves-and-each-answer-shows-what-it-used.md#update--2026-11-27-a-personal-goal-belongs-to-the-account) for account-owned goals. The [amendment of 2026-12-05](#amendment-of-2026-12-05-a-person-can-ask-with-no-workspace) (accepted, Felix 12-05 call) adds a personal conversation with no workspace.

**Amended by:** [ADR 0178](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md) applies R1–R4 to the member's AI choice in decision 6.

**Amended by:** the [amendment of 2026-12-06](#amendment-of-2026-12-06-one-mentoring-history-and-each-turn-has-one-work-context) (accepted, Felix 12-05 call) keeps one mentoring history and gives each turn one work context. It uses relevant sources automatically and states what deleting removes.

**Builds on:**

- [ADR 0120](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0120-a-conversation-thread-has-one-inbox-and-runs-one-turn-at-a-time.md) (threads, inbox items and turns)
- [ADR 0079](0079-one-agent-system.md) (one sandbox for each subject)
- [ADR 0081](0081-one-server-role-and-sandboxes-that-reach-only-the-server.md) (runs, leases and the outbox)
- [ADR 0093](0093-members-see-activity-a-workspace-can-publish-its-public-work-and-private-practice-feedback-has-one-reader.md) (private practice feedback has one reader)

**Relates to:**

- [ADR 0150](0150-an-outcome-renders-from-rows-as-an-item-card-or-a-citation-token.md) (item cards and citation tokens)
- [ADR 0123](0123-slack-is-a-channel-into-the-one-conversation.md) (the Slack route)
- ADR 0132 and ADR 0133 (proposed in #4865: personal records and check-ins)

## Context

[ADR 0082](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0082-a-developer-has-one-heph-conversation-and-its-ledger-is-hephs-memory.md) states the conversation at 1.0 as 21 rules.
The proposals of this set change many of them: [ADR 0120](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0120-a-conversation-thread-has-one-inbox-and-runs-one-turn-at-a-time.md) changes steering, Stop, submissions, the commit and the digest. [ADR 0123](0123-slack-is-a-channel-into-the-one-conversation.md) changes Slack. ADR 0132 and ADR 0133 change memory and the digest.
A reader would have to subtract several proposals from one accepted ADR to learn what the conversation does.

This ADR supersedes ADR 0082 once.
It states the conversation as rules, in the terms of ADR 0120, and its table says where each rule of ADR 0082 now lives.
The other ADRs of the set do not amend ADR 0082.

The conversation agent of ADR 0120 runs the turns of these threads. Hephaestus is the application, not an agent.

## Decision drivers

- A person has one place to talk to Hephaestus in each workspace. The app shows all of it.
- An answer starts fast, because the person waits for it.
- A message that Hephaestus starts never moves under the person's eyes and never changes after it is stored.
- A reply a day later finds the context of the item that it is about.
- Erasure, export and tenancy work on rows that Hephaestus owns.

## Considered options

1. **Keep ADR 0082 and add each proposal as an update block.** The reader subtracts several documents. ADR 0082 would get its third and fourth update, which the README answers with a superseding ADR.
2. **One conversation across all workspaces.** A single transcript mixes employers. SQL tenancy then needs an exception for each entry, and a lesson from one team can reach another team's turn.
3. **Many chats for each person, as general assistants have.** Context splits, and a result has no one home. [ADR 0057](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0057-one-heph-conversation-per-developer.md#considered-options) and ADR 0082 already priced and declined this.
4. **One conversation for each account and workspace, held in private threads, with streamed answers (chosen).**

## Decision

Option 4.

1. **One conversation for each account and workspace.** The account owns it. It is the set of the account's private threads in that workspace ([ADR 0120](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0120-a-conversation-thread-has-one-inbox-and-runs-one-turn-at-a-time.md) decision 1). These are the main thread, message threads and work threads.
2. **A message thread** starts under one message and never merges back. It is one level deep. A Slack direct message thread reply opens one.
3. **A work thread** has the key account, workspace and item. It starts when the person selects **Reply** on an item card, or asks from the extension on the item's page. Its anchor is the item's current results, read from rows at each turn.
4. **A proposed cross-workspace view** shows the conversations of all the account's workspaces together. Each message carries a workspace chip. The view reads each workspace under its own tenancy and stores nothing.
5. **Only the owner reads the conversation.** No staff role reads it. ADR 0125 (proposed in #4863) deletes View as user.
6. **Hephaestus answers where its model is ready,** within the member's AI choice. A member who chose No AI still reads the conversation. Hephaestus writes no message and no item card about that member.

   Inbox items, one turn at a time, cancel, steering and Stop are [ADR 0120](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0120-a-conversation-thread-has-one-inbox-and-runs-one-turn-at-a-time.md) decisions 2 to 9. This ADR does not restate them.

7. **An answer to the owner in the app is a streamed response.** It streams token by token while the turn runs. Each visible unit passes the known-check rule of [ADR 0150](0150-an-outcome-renders-from-rows-as-an-item-card-or-a-citation-token.md) decision 4 before it streams.
   - A Slack answer posts as one complete message ([ADR 0120](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0120-a-conversation-thread-has-one-inbox-and-runs-one-turn-at-a-time.md) decision 6).
8. **A message from Hephaestus is written complete.** A background turn commits it whole, at its commit, and never streams it. It has a message summary, a reason line, and at most three more lines.
9. **An entry that Hephaestus wrote never changes.** A wrong message gets a correction below it, with a reference to the wrong message.
   - An entry that the person wrote in Slack follows Slack ([ADR 0123](0123-slack-is-a-channel-into-the-one-conversation.md)). A Slack edit stores a new revision and keeps the earlier one. A Slack delete redacts the text.
   - An entry that the person wrote in the app never changes.
10. **The client groups consecutive messages from Hephaestus,** such as "3 reviews". The stored messages do not change.
11. **The view never jumps.** If the person has scrolled up or types, a "New" marker shows where unread messages start.
12. **A requested result appears where it was requested,** on the route of the thread that asked ([ADR 0120](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0120-a-conversation-thread-has-one-inbox-and-runs-one-turn-at-a-time.md) decision 8). A task kind can limit its result to the app (ADR 0120 decision 16).
13. **The ledger is the memory of the conversation.** Each turn rebuilds its request from rows. The ledger, the personal records of ADR 0132 and the summaries are the only memory.
14. **Commit, then show.** The server commits a row before a client shows it. No row stores a partial answer. The stream travels in `NOTIFY` frames below 8000 bytes.
15. **Compaction** covers only the committed prefix. A pending message is never in a summary. An entry of inbox events keeps its provenance mark.
16. **"What Hephaestus used"** under each answer lists the personal records and entries that the answer drew on.
17. **Hephaestus reads, and never builds or writes.** It reads its context folder and loads repositories. It cannot build, run tests or write to a repository.
18. **Erasure stops the ledger.** Each ledger write holds the owner's person-data write fence. Entries expire 400 days after they were written, unless the person keeps an item (ADR 0132).
19. **Ratings come from Helpful and Not helpful only.** Hephaestus reads no Slack reaction.
20. **Every model call of a turn counts against that turn.** No usage report shows conversation usage for one person.
21. **The weekly digest** stays opt-in for a person who does not turn on the weekly reflection. For a person who does, the reflection replaces the digest and carries its links (ADR 0133).

### What this changes in other ADRs

ADR 0082 is superseded. Each of its decisions lives here now:

| ADR 0082 decision | Now |
| --- | --- |
| 1. One conversation | Decision 1. Steering returns at the tool-result boundary, for compatible input only ([ADR 0120](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0120-a-conversation-thread-has-one-inbox-and-runs-one-turn-at-a-time.md) decision 9). |
| 2. Hephaestus threads | Decision 2, as message threads. Decision 3 adds work threads. |
| 3. Only the owner reads it | Decision 5. No instance admin reads the conversation through View as user. |
| 4. Hephaestus answers where its model is ready | Decision 6 |
| 5. The answer appears where the developer asked | Decision 12 and [ADR 0123](0123-slack-is-a-channel-into-the-one-conversation.md). A background message can also go to the Slack direct message. |
| 6. A Slack reply is never posted twice | [ADR 0123](0123-slack-is-a-channel-into-the-one-conversation.md) decision 7 and [ADR 0151](0151-each-external-write-has-one-delivery-key-and-is-read-back-never-retried-blindly.md). The key is the covered set of source keys, not one question. |
| 7. Stop | [ADR 0120](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0120-a-conversation-thread-has-one-inbox-and-runs-one-turn-at-a-time.md) decision 9. Stop settles within a deadline. |
| 8. Ratings | Decision 19 |
| 9. The ledger is the memory | Decision 13. ADR 0132 adds noted records, so the ledger is no longer the only memory. |
| 10. Context management | Stays in substance. Decision 15 adds the provenance mark. |
| 11. Submissions | [ADR 0120](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0120-a-conversation-thread-has-one-inbox-and-runs-one-turn-at-a-time.md) decisions 2, 3 and 7. The dedupe key takes the role of `request_id`. The limit of 3 follow-ups goes. |
| 12. Commit, then show | Decision 14 |
| 13. A turn stores its entries once | [ADR 0120](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0120-a-conversation-thread-has-one-inbox-and-runs-one-turn-at-a-time.md) decision 10, the commit rule |
| 14. Hephaestus shows a piece of feedback at most once | [ADR 0150](0150-an-outcome-renders-from-rows-as-an-item-card-or-a-citation-token.md). A citation token takes the role of `show_feedback`. |
| 15. Hephaestus reads, and never builds or writes | Decision 17 |
| 16. Erasure stops the ledger | Decision 18 |
| 17. Retention | Decision 18. A kept-in-mind item that the person keeps follows record retention (ADR 0132). |
| 18. Turn accounting | Decision 20 |
| 19. The weekly digest is opt-in | Decision 21 and ADR 0133 |
| 20. A note points to the digest | Stays in substance |
| 21. A model writes the digest and nudges | [ADR 0120](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0120-a-conversation-thread-has-one-inbox-and-runs-one-turn-at-a-time.md) decision 4. A digest and each check-in are scheduled inbox items on the main thread. A check-in of ADR 0133 replaces the nudge. The `DIGEST` run kind goes. |

[ADR 0093](0093-members-see-activity-a-workspace-can-publish-its-public-work-and-private-practice-feedback-has-one-reader.md) rule 18 stays. The conversation has the same one reader.

## Consequences

- Good: one record serves the app, Slack, the extension, search, export and erasure.
- Good: a reply on a card a day later opens the work thread of that item, with its results.
- Good: a lost sandbox loses no conversation, because every turn rebuilds from rows.
- Good: one ADR replaces ADR 0082, so a reader subtracts nothing.
- Bad: a person who works in several workspaces has several conversations. The cross-workspace view shows them together, but a turn reads only its own workspace.
- Bad: a correction leaves the wrong message in place. The person reads both.
- Bad: the upgrade maps existing conversations to main threads, and the threads of ADR 0082 to message threads.

## Confirmation

Not enforced. The implementing issues add the checks below, and review of each implementing pull request catches a missing one. They are:

- OneConversationPerWorkspaceTest fails when one account has two main threads in one workspace.
- WorkThreadKeyTest fails when two replies on one card open two work threads.
- EntryRevisionTest fails when an entry that Hephaestus wrote changes.
  It also fails when a Slack edit of a person's entry loses the earlier revision.
- NoStaffConversationReadTest fails when a staff route returns an entry of another account.
- The tests of ADR 0082 that cover its decisions 4, 8, 10, 12 and 15 to 20 stay.

## Amendment of 2026-12-05: a person can ask with no workspace

**Status of this amendment:** Accepted (Felix, 12-05 call). The amendment of 2026-12-06 replaces its items 3 and 4.

Decision 1 keys every conversation by account and workspace.
So a person without a team workspace has no place to ask.
[ADR 0126](0126-a-person-has-one-relationship-and-a-personal-space.md) decision 4 would create a personal space for that question.
That makes the person switch into a workspace of their own before they can ask.

This amendment adds one conversation to decision 1. The other decisions do not change.

1. **One personal conversation for each account.** The account owns it, and it has no workspace.
   - It runs on the account-owned mentor runtime ([ADR 0158](0158-the-mentor-orders-commitments-per-person-and-answers-per-request.md)).
   - The PostgreSQL owner policy is its access boundary, as for the personal goal ([ADR 0157](0157-the-mentor-core-keeps-what-the-person-saves-and-each-answer-shows-what-it-used.md#update--2026-11-28-one-goal-for-each-account-and-a-project-only-scopes-its-practice-links)).
   - Asking in it creates no personal space ([ADR 0126](0126-a-person-has-one-relationship-and-a-personal-space.md), amendment of 2026-12-05).
2. **It has a main thread and message threads.** It has no work threads, because an item belongs to a workspace (decision 3). A question about an item opens the work thread in that item's workspace.
3. **What it reads.** The amendment of 2026-12-06, items 3 and 4, replaces this item.
4. **One history.** The amendment of 2026-12-06, item 1, replaces this item.
5. **The other decisions apply as written.** Decisions 5 to 21 apply to the personal conversation, with these readings:
   - Decision 5: only the owner reads it. No staff role reads it.
   - Decision 6: the person's AI choice for personal questions decides whether Hephaestus answers.
   - Funding follows [ADR 0126](0126-a-person-has-one-relationship-and-a-personal-space.md) decision 5 and its funding amendment of 2026-12-05 (accepted). By default a run uses the personal allowance under the instance cap. A workspace sponsorship for a named purpose pays only when the person chooses it for the request. The same instance switch turns personal runs off.
   - Decision 18: each ledger write holds the owner's person-data write fence.
   - Slack does not reach it. [ADR 0123](0123-slack-is-a-channel-into-the-one-conversation.md) does not change.
   - Decision 21 does not apply. The digest and the weekly reflection stay with their workspaces.

Where reflections live is decided in [ADR 0132](0132-personal-records-are-written-by-the-persons-act-or-noted-from-their-own-words.md), amendment of 2026-12-05. This amendment does not change [ADR 0129](0129-learning-travels-as-the-persons-own-words-to-authorized-workspaces.md).

**Confirmation of this amendment** (added by its implementing issues):

- A test fails when an account with no team workspace cannot ask, or when asking creates a personal space.
- A test fails when one account has two personal conversations.
- A test fails when a personal-conversation turn reads a workspace row.
- A test fails when a workspace turn reads the personal conversation.
- NoStaffConversationReadTest also covers the personal conversation.
- A test fails when a personal-conversation write passes the erasure fence.

## Amendment of 2026-12-06: one mentoring history, and each turn has one work context

**Status of this amendment:** Accepted (Felix, 12-05 call): V1, C1 and cross-context.

A person moves between their own questions and their work, and expects one Hephaestus.
This amendment keeps one history and fixes which sources each turn reads, so that the experience can change context while the policy stays fixed.

1. **One mentoring history, with views.** The personal conversation and the private conversations about work are one account-owned history ([ADR 0132](0132-personal-records-are-written-by-the-persons-act-or-noted-from-their-own-words.md), amendment of 2026-12-05).
   - The account view shows all of it. A project view shows the threads whose work context is that project.
   - No project keeps a second transcript or a private chat record of its own. This amends decision 1, which keys each conversation by workspace.
   - Team history stays with the team, in its team place ([ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md)).
   - Only the person reads this history. No staff role reads it (decision 5).
   - Slack-provided content is the exception. It leaves when Slack access ends ([ADR 0123](0123-slack-is-a-channel-into-the-one-conversation.md), amendment of 2026-12-06).
2. **Each turn has one work context.** The work context is personal, or one workspace, project or item. The server fixes it before the turn reads a source.
   - Hephaestus infers the context and shows it. When the scope is ambiguous, it asks.
   - Only the person's act changes the context for the next turn. A change carries no content of earlier turns into a context where the person cannot read it.
   - A personal question about an item opens a thread with that item as its context.
3. **C1: Hephaestus uses relevant sources automatically (decided by the maintainer on 2026-12-05).** A turn uses the relevant sources of its work context that the person can already read.
   - Examples are a review, a diagram or a team discussion.
   - The person picks no source for each turn. There is no signals-only mode, no switch to turn it on and no Closed default.
   - Each read checks current authorization ([ADR 0134](0134-the-authorization-recheck-runs-at-three-boundaries-with-two-authorization-generations.md)). The turn searches only the work context, never unrelated workspaces.
   - **What Hephaestus used** shows each source that the answer used ([ADR 0157](0157-the-mentor-core-keeps-what-the-person-saves-and-each-answer-shows-what-it-used.md) decision 8).
   - Retrieval grants no delivery to another audience, no permanent copy and no access after revocation. A revoked source shows "Source unavailable" and leaves new answers.
   - The processor rule of the source workspace applies to the turn that reads it ([ADR 0178](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md) R4).
   - A Slack turn keeps [ADR 0161](0161-a-verified-slack-dm-can-use-personal-context-with-a-grant.md).
4. **Hephaestus reasons across allowed records.**
   - It reuses the references that records already hold. Examples are a submitted version and its review, or a pull request and its issue.
   - It cites the sources that it actually used. It marks an inferred relationship as inferred, and a recorded one as recorded.
   - No person must link a board to a merge request by hand. There is no map for each host, no relationship manager and no invalidation subsystem.
   - Hosts share the SDK for plumbing. Each host keeps its own interface and applies the same server policy.
5. **Earlier conversations stay available.** A turn can reuse an earlier conversation when it is clearly relevant, and cites it. A passing remark never becomes a durable profile fact.
6. **What deleting removes.** Deleting a message, a thread or a conversation erases its entries and the conversation copies derived from them.
   - It does not delete a Practice Review, a Result, a Problem or Feedback.
   - These records keep their own owner and retention ([ADR 0180](0180-a-workspace-ends-on-one-date-and-its-archive-stays-readable.md) decision 9).

**Confirmation of this amendment** (added by its implementing issues):

- A test fails when a turn reads a source outside its work context.
- A test fails when a turn reads a source that its person cannot currently read.
- A test fails when a turn reads another workspace that is not its work context.
- A test fails when an output of a turn reaches a reader who cannot read a source that it used.
- A test fails when a revoked source reaches a new answer.
- A test fails when **What Hephaestus used** leaves out a source that the answer used.
- A test fails when a project view shows a thread of another work context.
- A test fails when a staff route returns the history.
- A test fails when deleting a conversation changes a Practice Review, Result, Problem or Feedback.

## Revisit trigger

- People ask for one transcript across workspaces, and an employer boundary allows it.
- A work thread grows past the budget of one turn's context in normal use.

## Sources

- PostgreSQL 18, [NOTIFY](https://www.postgresql.org/docs/18/sql-notify.html). A payload "must be shorter than 8000 bytes", and events are "not delivered until and unless the transaction is committed". This keeps the frames and the commit order of decision 14.

## Update — 2026-12-09: the weekly digest is retired

The weekly digest no longer exists. A conversation shows the digests that it already holds as read-only history, and no code writes a new one. The rules of this decision for the conversation and its answers stand.

**2026-12-26.** Earlier digests are now ordinary messages. Their date range replaces the instruction to the model. The list of feedback is gone. A separate recap keeps its text.
