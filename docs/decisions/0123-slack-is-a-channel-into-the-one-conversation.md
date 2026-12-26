# ADR 0123: Slack is a channel into the one conversation

**Status:** Accepted
**Date:** 2026-11-24
**Authors:** Felix T.J. Dietrich

**Amended by:** [ADR 0161](0161-a-verified-slack-dm-can-use-personal-context-with-a-grant.md) for decisions 4–5 and the DM fallback. The [ADR 0132 amendment of 2026-12-05](0132-personal-records-are-written-by-the-persons-act-or-noted-from-their-own-words.md#amendment-of-2026-12-05-a-persons-own-records-and-mentoring-history-belong-to-the-account) (accepted, Felix 12-05 call) retires noted records, so decision 5 no longer lists them. The [amendment of 2026-12-06](#amendment-of-2026-12-06-slack-provided-content-leaves-when-slack-access-ends) (accepted by Felix on 2026-12-22, with a waiting time of 7 days) deletes Slack-provided content when Slack access ends.

**Builds on:** [ADR 0120](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0120-a-conversation-thread-has-one-inbox-and-runs-one-turn-at-a-time.md) (one route for each turn), [ADR 0121](0121-a-composer-on-a-shared-thread-writes-feedback-on-the-work-and-cannot-read-private-data.md) (the audience rule and shared threads), [ADR 0151](0151-each-external-write-has-one-delivery-key-and-is-read-back-never-retried-blindly.md) (delivery keys and readback)

**Relates to:** ADR 0132 (proposed in #4865: help settings, goals and noted records)

## Context

On main, a person can ask Hephaestus in a Slack direct message.
The question and its answer go into the person's one conversation ([ADR 0082](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0082-a-developer-has-one-heph-conversation-and-its-ledger-is-hephs-memory.md) decision 5).
A Slack question gets its answer in Slack, and an app question never goes to Slack.
A Slack reply is never posted twice (decision 6).
One Slack team connects to one workspace.
Main has no handler for a mention in a Slack channel.

With [ADR 0120](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0120-a-conversation-thread-has-one-inbox-and-runs-one-turn-at-a-time.md), Hephaestus also speaks first: results, check-ins and item cards.
Some people live in Slack and want them there.
A Slack workspace's owner can export direct messages, so Slack is a place that other people can read later.
A Slack channel is read by everyone in it.
ADR 0082 names team channels as a revisit trigger, and says that a channel needs its own ADR.

## Decision drivers

- One conversation, with one record of each message. No place holds a fact that the app does not have.
- The app is complete. Another place may lack a control, never a fact.
- Personal context enters a place that other people read only by the person's explicit grant.
- A Slack post is never duplicated, also after Slack retries or a restore.
- A team can ask about the work in its channel without a private leak.

## Considered options

1. **Slack as a mirror.** Every app message and answer is copied to Slack. App-only text lands in a place that the employer can export, and every copy must stay in sync.
2. **Sync both ways.** Edits and deletes cross in both directions. Two writers of one message need conflict rules, and Slack's rate limits delay the app.
3. **Slack as a second home.** Slack keeps its own state, for example as the phone client. It drifts from the app and cannot show cards, threads, memory or every reverse state.
4. **Slack as a channel into the one conversation (chosen).** Each entry has one origin. Hephaestus-owned state flows to Slack one way, by revision.

## Decision

Option 4.

1. **One conversation for each account and workspace, in PostgreSQL.** Slack reads and writes it as a client. No Slack state exists that the app does not have.
2. **Each entry has one origin and is written once.**
   - A person's message belongs to the place where the person typed it.
   - No entry typed in the app is copied to Slack.
   - A Slack edit of the person's message changes the entry's text and starts no new answer.
   - A Slack delete of the person's message redacts the entry and stops its turn.
3. **The route is fixed when a turn is claimed.** Each turn has one route ([ADR 0120](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0120-a-conversation-thread-has-one-inbox-and-runs-one-turn-at-a-time.md) decision 8).
   - A message pins the route of its surface: the app or the Slack direct message.
   - A requested result follows the route where the person asked. A task kind can limit its result to the app ([ADR 0120](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0120-a-conversation-thread-has-one-inbox-and-runs-one-turn-at-a-time.md) decision 16).
   - For other background input, the contact policy chooses the app or Slack at the claim.
   - The contact policy is the server rule that decides whether and where Hephaestus may reach a person now. ADR 0139 (proposed in #4865) decides it.
   - A Slack direct message that Hephaestus starts is an interruption. ADR 0139 (proposed in #4865) owns its rules.
   - Input that only the app may show waits for an app turn.
4. **A Slack turn reads the entries that Slack may show.**
   - It never uses, mentions or paraphrases an app-only entry.
   - No Slack render holds a count, a timing or a presence hint derived from app-only entries. A fixed "Open in app" link is the only pointer.
5. **The Slack detail level.** The person chooses **Full** or **Notice**.
   - Every Slack render, card update, notice and action response is rebuilt at send. It uses the current level. It reads only sources that all readers of the route may read, or that a current Full grant covers.
   - A change of the level bumps the Slack level epoch. The epoch fences queued Slack effects and runs that read under Full. The server checks it before the model call, the commit and the send.
   - Slack messages that were already posted stay.
   - Full carries the message summary and the card blocks.
   - Notice carries a fixed notice line and an Open button.
   - The default is Notice. Full needs the export notice first. "Keep my context out of Slack" selects Notice.
   - Full is the explicit Slack grant. It is the one stated exception to the audience rule ([ADR 0121](0121-a-composer-on-a-shared-thread-writes-feedback-on-the-work-and-cannot-read-private-data.md) decision 1).
   - At every level, a Slack turn reads the person's language and answer length. They shape the form of an answer, and they are no record of work.
   - Under Full, a Slack turn also reads the person's other help settings, goals and noted records of this workspace. This list is closed.
   - It never reads an app-only entry, a summary, a kept-in-mind item, a private check outcome or another workspace's record.
   - At Notice, a Slack turn reads no personal record beyond language and answer length.
6. **Cards go to Slack one way, by revision.**
   - An update goes only to posts with a lower posted revision. Decision 5 rebuilds its blocks at send.
   - Each post has at most one pending update. A card update notifies nobody.
   - Only the 3 newest posts of a card within 14 days update. Older posts stay frozen with their "as of" time.
   - A card action in Slack, such as Mark card done, writes the record in PostgreSQL.
7. **Slack delivery keys** follow [ADR 0151](0151-each-external-write-has-one-delivery-key-and-is-read-back-never-retried-blindly.md) decision 1.
   - An answer or a message keys on the direct message and the source keys that it covers, at most 10.
   - So a Slack turn takes at most 10 source keys, at the claim and by steering. The rest stays pending for the next turn.
   - The Slack message metadata carries that set. Readback and restore read it.
   - A card update keys on the post and its update generation.
8. **Recovery.** A scan of the active direct messages runs at startup and every hour.
   - A recovered message and its live event share one source key.
   - The inbox removes the duplicate before it changes a timer or cancels a turn.
9. **A mention in a Slack channel opens a channel thread.** A channel thread is a shared thread of the workspace. Its key is the Slack team, the channel and the thread `ts`.
   - The composer of [ADR 0121](0121-a-composer-on-a-shared-thread-writes-feedback-on-the-work-and-cannot-read-private-data.md) runs its turns.
   - Each mention is one inbox item. One turn takes the mentions of one person only.
   - The channel reader set is every member of the channel, guests, Slack Connect people and the export reader included.
   - The turn reads the Slack thread, public repository data and the channel-readable catalog entries that every reader may read. Nothing else.
   - The channel-readable mark only restricts an entry that every reader may already read. It authorizes no reader.
   - When the server cannot prove that coverage, the answer uses public repository data only.
   - The server checks the reader set at read and again at send.
   - The turn never reads practice-page copies, conversation feedback, private check outcomes, cards or a person's standing.
   - Its one tool posts one complete answer in the mention's thread, through the outbox.
   - Each answer has **Continue privately**. It opens a message thread in the clicker's own conversation, with a link to the channel thread. Nothing moves back to the channel.
10. **Who may ask in a channel.** A linked, active member whose AI choice allows a model. Others get one ephemeral reply. The workspace's model budget pays.
11. **Channel threads have no memory and post nothing first.** A channel thread is erased 30 days after its last turn, or with its channel or connection.
12. **Admin controls, each with its reverse.** A workspace admin turns channel answers on or off, for the workspace and for each channel. Each catalog entry is channel-readable only when an admin marks it. The default is off.
13. **One Slack team for each workspace.** Slack guests and Slack Connect people are never answered, but they count as channel readers (decision 9). Organization-wide installation is a later decision.

### What this changes in other ADRs

- [ADR 0131](0131-a-person-has-one-conversation-in-each-workspace-and-its-answers-stream.md) supersedes ADR 0082. Its table lists how this ADR changes ADR 0082 decisions 5 and 6.
- ADR 0082's revisit trigger "Team channels need Hephaestus" is answered by decisions 9 to 12.

## Consequences

- Good: the app shows everything. A person who leaves Slack loses nothing.
- Good: no entry that the person typed in the app reaches a place that the employer can export.
- Good: a team asks about the work in its channel, and private data stays out of it.
- Good: a Slack post is never duplicated after Slack retries, a recovery scan or a restore.
- Bad: a person who reads only Slack misses app-only entries. Slack shows only a fixed "Open in app" link.
- Bad: at Notice, Slack shows less, and the person must open the app for content.
- Bad: at Full, the person's goals, noted records and help settings can shape text that a Slack export holds. The export notice says so first. A later change to Notice does not remove posted messages.
- Bad: old card posts in Slack stay frozen and can show an old state, with their "as of" time.
- Bad: a channel answer cannot use private repository content. The asker must continue privately.
- Bad: in a channel with a guest or a Slack Connect person, answers use public repository data only.

## Confirmation

Not enforced. The implementing issues add the checks below, and review of each implementing pull request catches a missing one. They are:

- AppCanaryNotInSlackTest fails when text from an app-only entry of a mixed thread reaches a Slack answer.
- AppCheckInNotInSlackTurnTest and AppSummaryNotInSlackTurnTest fail when app-only context reaches a Slack turn.
- RestoreBatchedSlackAnswerTest fails when a restore gives a second answer to a covered message.
- SlackClaimCoverageBoundTest fails when a Slack turn claims more than 10 source keys.
- SlackGrantReadsTest fails when a Slack turn reads more than language and answer length at Notice. It also fails on a record outside the closed list at Full.
- SlackCardUpdateKeyTest fails when a card update and a delete of one post share a key.
- InterleavedMentionsTest fails when one channel turn holds another person's pending mention.
- ChannelMessageDeletedBeforeClaimTest fails when a mention that Slack deleted before its claim gets an answer.
- A channel fixture fails when a catalog entry that is not channel-readable appears in a channel answer.

## Revisit trigger

- People ask for proactive posts in a team channel.
- A workspace needs more than one Slack team, or an organization-wide installation.
- Over four weeks, most Slack users choose Full. Then the default can change.

## Sources

- Slack, [Export your workspace data](https://slack.com/help/articles/201658943-Export-your-workspace-data). On some plans, owners can export "public channels, private channels, and direct messages". This is why Notice is the default and Full needs a notice first.
- Slack, [chat.update](https://docs.slack.dev/reference/methods/chat.update/). "Any message with a bot_id never shows the (edited) label." A card update by revision therefore reads as the current state and notifies nobody.
- OpenClaw, [Channels and routing](https://docs.openclaw.ai/channels/channel-routing). "The model does not choose a channel", and fixed rules route each reply. Decision 3 fixes the route in code at the claim.

## Amendment of 2026-12-06: Slack-provided content leaves when Slack access ends

**Status of this amendment:** Accepted. Felix decided it on 2026-12-22, with the waiting time and the reconnect rule below. It records a constraint of the [Slack App Developer Policy](https://docs.slack.dev/developer-policy/) § Use of Data (effective 2024-12-10). It is not a reversal of V1. V1 still holds for everything that is not Slack-provided content ([ADR 0132](0132-personal-records-are-written-by-the-persons-act-or-noted-from-their-own-words.md), amendment of 2026-12-05).

When a user removes the app, the policy requires deletion of the data that users provided through Slack. Messages are included, and the limit is 14 business days.

- **When Slack access ends,** Hephaestus deletes the Slack tokens at once, also from backups ([Slack security guidance](https://docs.slack.dev/concepts/security)).
  Slack access ends at an uninstall, at a token revocation, or when a person disconnects their Slack account.
  A person's disconnect is treated like an uninstall for that person. This is the safe reading of the policy.
- **Within 14 business days,** it deletes all Slack-provided content of the scope that ended, and Hephaestus's replies there.
  - An uninstall: every direct message, channel thread and file of that Slack workspace.
  - A person's disconnect: that person's direct messages and the messages that they posted through Slack.
  - The deletion is a privacy fact in the journal of [ADR 0140](0140-privacy-facts-go-to-a-journal-and-a-restore-reapplies-them.md), so a restore applies it again.
- **An uninstall or a revoked token waits for 7 days.** Access closes and the token goes at once. The erasure follows 7 days after Hephaestus received the notice from Slack, well inside the 14 business days.
  - The date counts from the receipt of the notice. A notice that Hephaestus handles late does not move Slack's limit.
  - Until the date, nothing uses the data: no sync, no review and no answer. A person can still read their own conversation in the app.
  - A verified reconnect of the same Slack workspace before the date keeps the data. An uninstall by mistake then loses nothing.
  - Another Slack workspace cannot connect before the date, because the erasure covers the whole Hephaestus workspace. An admin first erases the data.
  - An admin can erase the data at once. An admin's disconnect of an active connection has no waiting time.
  - A request of one person, such as an erasure or an opt-out, does not wait for the date. The retention limits do not wait either.
- **What stays.** An account-owned item that the person saved or confirmed in the app stays. Examples are a goal or a next step.
  [ADR 0129](0129-learning-travels-as-the-persons-own-words-to-authorized-workspaces.md), amendment of 2026-12-05 (C3), owns this. An item that exists only as Slack text is Slack-provided content and leaves.
- **No special download.** The normal account export applies. Nothing asks the person to save their Slack history first.
- **The app conversation does not change.** Only content that came through Slack leaves.
- This replaces the consequence "A person who leaves Slack loses nothing". The app keeps everything that is not Slack-provided content.

**Confirmation of this amendment** (added by its implementing issue):

- A test fails when a Slack token survives an uninstall, a token revocation or a person's disconnect.
- A test fails when Slack-provided content of the ended scope, or Hephaestus's replies there, remain after the deletion window.
- A test fails when that deletion removes a goal or a next step that the person saved in the app.
