# ADR 0132: Personal records are written by the person's act or noted from their own words

**Status:** Accepted
**Date:** 2026-11-24
**Authors:** Felix T.J. Dietrich

**Amended by:** [ADR 0157](0157-the-mentor-core-keeps-what-the-person-saves-and-each-answer-shows-what-it-used.md) (record kinds, the first save path, and how a record reaches a turn)

**Amended by:** the [amendment of 2026-12-05](#amendment-of-2026-12-05-a-persons-own-records-and-mentoring-history-belong-to-the-account) (accepted, Felix 12-05 call: the account owns a person's records and mentoring history, decisions 2 to 6 and 10).

**Builds on:** ADR 0131 (proposed in #4862, the conversation and its ledger)

**Relates to:** [ADR 0133](0133-a-check-in-is-an-agreed-contact-with-a-scope.md) (a check-in is saved like a record)

## Context

On main, the conversation ledger is the only memory ([ADR 0082](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0082-a-developer-has-one-heph-conversation-and-its-ledger-is-hephs-memory.md) decision 9).
Hephaestus writes no notes, and a summary is the only thing that outlives the 400-day retention.
A person who says "short answers, command first" must say it again in every workspace, and after each compaction.
A goal has no row, so nothing can follow up on it.

Memory that shapes answers is also a risk.
A model can misread the person, and a wrong note travels into every later turn.
Text that someone else wrote, such as a pull request description, can try to plant a note.
The real constraint is that the person can see and fix everything that shapes an answer, and that only the person's own words become memory.

## Decision drivers

- The person tells Hephaestus a fact once.
- The person sees everything that Hephaestus keeps in mind, and can forget any item in one step.
- Only the person's own words become memory. Text that code can trace to another source never does.
- A note is never evidence about the person's work.
- A card asks for a decision only where the decision is real.
- Each act on a record has a reverse.

## Considered options

1. **No memory beyond the ledger, as on main.** The person repeats facts, and nothing follows up on a goal. A summary keeps context only until the next erasure.
2. **A card to confirm each fact.** Every remembered fact waits on a card. The person must answer many small questions, and most people stop. ChatGPT, Claude and Copilot write memory without a card and show it in a list.
3. **Rules that the person writes by hand,** as Cursor rules are. Nothing is remembered unless the person edits a file. It fits configuration, not a conversation.
4. **Memory from the whole conversation, written by the model.** Text that others wrote can plant a note. A misread spreads with no visible source.
5. **Person-authored records, notes from the person's own words only, and one visible list with Forget (chosen).**

## Decision

Option 5.

1. **Help settings** belong to the account and apply in every workspace. They are a closed set: answer length, command first, language, form of address and help style.
   - Help style is "Give me a hint first" or "Just tell me".
   - A turn sets them from the person's own words, with no card. The person can also set them in Settings.
   - They carry no employer content.
2. **A person-authored record** is an `owned_record` in its home workspace. The goal is not one: it is a row of the account (ADR 0157, update of 2026-11-28).
   - Kinds are `PREFERENCE`, `CONTEXT`, `LESSON`, `REFLECTION`, `CORRECTION` and `GOAL`. Goals and memories are filtered views of it.
   - States are `ACTIVE`, `CLOSED` and `NEEDS_REVIEW`. Every state change that the person causes has a reverse.
   - Each revision records its author kind (`PERSON` or `HEPHAESTUS`) and the hash of the exact text shown.
3. **A noted record** has author kind `HEPHAESTUS` and kind `PREFERENCE` or `CONTEXT`.
   - A turn writes it from the person's own messages in that workspace, with no card.
   - Code checks that each cited entry has the person as its origin. A prompt rule alone is not enough.
   - The check covers the cited text, not only the entry. Some parts of the person's entry keep the origin of their source:
     - quote blocks
     - forwarded messages
     - attachments
     - link previews
     - tool output.
   - Code refuses a note that cites such a part.
   - A separate step writes the note's text. Its model input is only the cited text that has the person as its origin.
     So no other part of the entry can supply the note's content.
   - It is never evidence about the person's work, and never about a third party.
   - It never supports a card or another record. It never gets a transfer grant of ADR 0129.
   - The Slack level **Full** lets a Slack turn of the same workspace read it. ADR 0123 decision 5 owns that list.
   - It never travels. The person's **Keep** turns it into a person-authored record with author kind `PERSON`. Only then can **Take along** transfer it.
4. **A kept-in-mind item** comes from compaction and stays in its workspace for 400 days. The person can keep it.

5. **One list shows every kind.** It holds the help settings and, for each workspace, the noted records and the kept-in-mind items, with their sources.
6. **Each line has up to three actions.**
   - **Forget** redacts the item and leaves a tombstone. Hephaestus does not note it again until the person says it again.
   - A Forget or a Not right also fences every running turn that read the item. ADR 0134 (proposed in #4863) owns that fence.
   - **Not right** records a correction request. The item stops shaping answers until new evidence supports it.
   - **Keep** turns a kept-in-mind item into a person-authored record, under record retention.
7. **Freshness.** A noted `CONTEXT` record expires 120 days after its last use or confirmation. Help settings and noted preferences do not expire.
8. **A new note on the same subject supersedes the old one.** The old one stays in the record's history. Notes never stack.
9. **The always-loaded block has a hard size limit.** It fills in this order: goals, corrections, help settings, preferences, context. Recall searches the rest.
10. **Retention belongs to the person.** Records stay until the person deletes them, erases the account, or leaves a workspace under a Closed policy. An operator may set a maximum of at least three years.

11. **An act on the person's own workspace saves in the conversation, with Undo.** A goal, a help setting or a check-in is saved at once. The entry says "Saved as a goal · Undo · Edit". Undo is the reverse, on the same acceptance path.
    - A local save never transfers. A transfer is the separate, confirmed **Take along** card of ADR 0129 (proposed in #4863) decision 8.
12. **A card appears only where a decision is real.** Examples are a transfer, a Slack place, a self-report and anything public.
13. **A card's payload never changes.** The server renders its consequence as codes with parameters, and a digest of them. The consequence says where the record lives, what it reaches, who reads it and when it comes.
14. **Acceptance runs in one transaction.** It checks the actor, the edits, the current consequence digest and the provenance reference. It also checks the policies and the limits, then applies the effect.
15. **The first commit wins.** A card whose consequence changed is refused with `changed-since-shown`. A declined card stays declined until its source changes.
16. **A model never writes a goal, a check-in or a person-authored record without the person's act.**

### What this changes in other ADRs

- ADR 0131 (proposed in #4862) supersedes ADR 0082. Its table lists the two decisions of ADR 0082 that this ADR changes: 9 (memory) and 17 (retention).
- ADR 0129 (proposed in #4863) owns how a person-authored record travels. This ADR only says that a noted record never does.

## Consequences

- Good: the person says a preference once, and it holds in every workspace.
- Good: everything that shapes an answer is in one list, and Forget works in one step.
- Good: code checks the origin of the cited text. So no part of an entry that keeps another source's origin can become a note.
- Bad: code cannot tell plain text that the person pasted from their own words. Such text counts as the person's words, because the person chose to say it. The list shows the note's source, and Forget removes it.
- Bad: a noted record can still misread the person. It stays in its workspace, it is never evidence, and the person can forget it.
- Bad: an item that the person never keeps is gone after 400 days, also when it was useful.
- Bad: a fact that the person states in Slack becomes a note in the team workspace of that Slack team. The export notice of ADR 0123 (proposed in #4862) says so.
- Bad: the hard limit of the always-loaded block means that some records reach an answer only through recall.

## Confirmation

Not enforced. The implementing issues add the checks below, and review of each implementing pull request catches a missing one. They are:

- NotedRecordOriginTest fails when a noted record cites an entry whose origin is not the person.
- NotedRecordQuotedTextTest fails when a noted record cites any of the five parts in decision 3 that keep their source's origin.
  An example is a quoted pull request.
- NotedRecordContentSourceTest fails when the step that writes a note gets input other than the cited text of the person.
- NotedRecordNeverTravelsTest fails when a noted record passes the transfer path without **Keep** and **Take along**.
- ForgetLatchTest fails when Hephaestus notes a forgotten item again before the person says it again.
- NoteSupersedesTest fails when two active notes on one subject exist.
- ChangedSinceShownTest fails when a card whose consequence digest changed is accepted.
- SaveUndoTest fails when Undo of a save in the conversation leaves the record or its effect.

## Revisit trigger

- Over four weeks, people use Forget or Not right on more than 10 % of noted records.
- People ask for a noted record to follow them across workspaces without **Keep** and **Take along**.
- An evaluation case shows a memory-induced agreement with a wrong claim.

## Sources

- OpenAI, [Memory FAQ](https://help.openai.com/en/articles/8590148-memory-faq). "You can ask ChatGPT to forget a saved memory or delete it from Memory settings." ChatGPT saves memories without a card. This supports option 5 over a card for each fact.
- GitHub, [Copilot memory](https://docs.github.com/en/copilot/concepts/agents/copilot-memory). People "can review the preferences Copilot has stored" and delete them. This supports one list with Forget. Its memories also expire without reinforcement, as a noted context record does here.

## Update — 2026-11-26: record kinds, the first save, and the typed read

[ADR 0157](0157-the-mentor-core-keeps-what-the-person-saves-and-each-answer-shows-what-it-used.md) changes four decisions and adds one rule.

- **Decision 2.** A kind enters the schema with its first caller. `GOAL` is first, and `CORRECTION` is second. The other kinds come with the change that writes them.
- **Decision 11.** The first save is the person's act in **What Hephaestus keeps in mind**, with **Undo**. The save in the conversation waits for the typed read below.
- **Decision 1.** The person sets help settings in Settings. A turn sets one from the person's own words only after the typed read below opens.
- **Decision 6.** **Forget** and **Not right** make every entry derived from the record stale. A stale entry stays in the owner's app view with a note. It never reaches a model, Slack or an export again.
- **New rule: a record reaches a model turn only through a typed server read.** The read binds the record ID and its revision to the attempt's basis before the bytes leave the server. A record never goes into the context folder or its archive. The read stays off until the durable basis records it and a removal fences it.

The reason: each copy path that the reviews of #5222 found came from a private fact that a model read before its basis existed.

## Amendment of 2026-12-05: a person's own records and mentoring history belong to the account

**Status of this amendment:** Accepted (Felix, 12-05 call). It states V1 and N-1 of that call.

[ADR 0157](0157-the-mentor-core-keeps-what-the-person-saves-and-each-answer-shows-what-it-used.md), amendment of 2026-12-06, says that a person's own records outlast access to a workspace.
This amendment says where they live and which kinds exist. It changes decisions 2 to 6 and 10. The other decisions do not change.

- **Decision 2: the account owns a person's goals, chosen next steps and personal mentoring history.**
  - A person-authored record has no home workspace. Its row carries the owner account. The PostgreSQL owner policy is its access boundary, as for the personal goal ([ADR 0157](0157-the-mentor-core-keeps-what-the-person-saves-and-each-answer-shows-what-it-used.md#update--2026-11-28-one-goal-for-each-account-and-a-project-only-scopes-its-practice-links), update of 2026-11-28).
  - A project and the account are two views of this one history. No project keeps a second profile, a copy of a goal or a private chat record of its own.
  - A record can link to a workspace record. The link row binds its workspace ([ADR 0084](0084-every-statement-on-workspace-data-binds-its-workspace.md)). It checks the reader's access each time it renders.
  - Team history stays with the team ([ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md)). No personal record copies it.
  - A useful ongoing goal carries forward when a project ends or a new one starts.
- **The kinds.** `GOAL`, `NEXT_STEP`, `REFLECTION`, `CORRECTION` and `PREFERENCE` are person-authored kinds. `LESSON` and `CONTEXT` enter only with a first caller.
- **N-1: a chosen next step is its own kind, `NEXT_STEP`.**
  - Only the person's act saves one. A suggestion from Hephaestus never becomes a next step by itself.
  - A next step is not a goal. Saving one never changes the goal.
  - A next step has its words, an optional link and the state open or done. Hephaestus adds no task manager: no assignee, no queue and no reminder beyond an agreed check-in.
  - After a meaningful pattern or a pause, Hephaestus may offer one optional private reflection. This is exploratory. It is not an engagement target, and it never asks for a goal during a corrective comment.
- **Decisions 3 to 6: Hephaestus keeps no second memory.**
  - Hephaestus writes no durable record from passing remarks. Noted records (decision 3) and kept-in-mind items (decision 4) are retired. Neither kind is built.
  - Ordinary conversations stay available. A turn can reuse an earlier conversation when it is clearly relevant.
  - **What Hephaestus used** then cites it ([ADR 0131](0131-a-person-has-one-conversation-in-each-workspace-and-its-answers-stream.md), amendment of 2026-12-06).
  - The one list of decision 5 shows the help settings and the person's own records. **Forget** and **Edit** stay. **Keep** and **Not right** for noted lines go away with those lines.
  - The origin check of decision 3 stays where it protects a record.
  - A quote block, a forwarded message, an attachment, a link preview or tool output is not the person's own words.
- **Decision 10.** A person's own records stay until the person deletes them or the account is erased.
  - Leaving a workspace, the end of a workspace and a removal do not delete them. A Closed policy does not delete them either.
  - Slack-provided content is the exception. It leaves when Slack access ends, with Hephaestus's replies there.
  - A goal or a next step that the person saved in the app stays ([ADR 0123](0123-slack-is-a-channel-into-the-one-conversation.md), amendment of 2026-12-06).
  - A passage can come from a source that the person can no longer read.
    [ADR 0129](0129-learning-travels-as-the-persons-own-words-to-authorized-workspaces.md), amendment of 2026-12-05 (C3), decides what happens to it.
  - Whether an operator maximum of at least three years still applies to them stays open (ADR 0157, amendment of 2026-12-06).

**Confirmation of this amendment** (added by its implementing issues):

- A test fails when a person-authored record row carries an owning workspace, or when another account reads it.
- A test fails when leaving a workspace, its end or a removal deletes a person's own record.
- A test fails when a suggestion becomes a `NEXT_STEP` without the person's act.
- A test fails when saving a next step changes the goal.
- A test fails when a turn writes a durable record that the person did not save.
- A test fails when a link to a workspace record renders for a reader who has lost access to it.
