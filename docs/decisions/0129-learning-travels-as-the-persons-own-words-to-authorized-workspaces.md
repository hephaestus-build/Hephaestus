# ADR 0129: Learning travels as the person's own words to authorized workspaces

**Status:** Accepted
**Date:** 2026-11-24
**Authors:** Felix T.J. Dietrich

**Not built yet.** The bundle schema exists. The full transfer between workspaces remains a design. See [#4973](https://github.com/hephaestus-build/Hephaestus/issues/4973) and [#4974](https://github.com/hephaestus-build/Hephaestus/issues/4974) (both closed).

**Amended by:** the [amendment of 2026-12-05](#amendment-of-2026-12-05-disclose-processing-at-use-and-what-stays-when-access-ends). Felix accepted its AM-1 and C3 at the 12-05 call, and its decision 12 stays proposed.
The [amendment of 2026-12-06](#amendment-of-2026-12-06-a-missing-origin-is-not-a-safeguard) is accepted: what decision 9 protects.

**Builds on:** [ADR 0126](0126-a-person-has-one-relationship-and-a-personal-space.md) (the personal space), [ADR 0128](0128-a-derived-record-keeps-its-basis-and-revocation-travels-by-generation.md) (provenance and revocation), [ADR 0130](0130-a-practice-has-a-portable-identity-and-growth-counts-independent-pieces-of-work.md) (portable practice identity)

**Relates to:** ADR 0132 (proposed in #4865, the plain local save), [ADR 0134](0134-the-authorization-recheck-runs-at-three-boundaries-with-two-authorization-generations.md) (an authority narrowing bumps a generation)

## Context

A person learns a lesson in one team and needs it in the next.
The work that taught the lesson belongs to the first team.
Its code, its pull requests and its review comments must never leave that workspace.
Some teams, such as an agency that does client work, cannot let even a summary leave.

Most employers run their own instance.
In-instance transfer serves shared instances: a university with many courses, a hosted instance or a large company.
Across instances, the person needs a download that they own.

A model can write a summary that holds a client's facts.
A classifier that searches the summary for such facts can miss one.
The real constraint is that only text with a proven author and closed fields may cross a workspace boundary.

## Decision drivers

- Evidence and work content never leave their workspace.
- Only the person's own words, or text that the person confirmed word for word, may travel.
- The source team, the destination team and the person each have a say.
- Every move is the person's act, visible and reversible.

## Considered options

1. **Learning stays inside each workspace.** A career outlives an employer. A person loses every lesson at each move.
2. **A model summary travels, behind a leak classifier.** A classifier is not proof. One miss moves a client's facts to another employer.
3. **A grant for each record and each destination.** The person already chose to move the record. A second grant for each record repeats that act and adds a screen to every move.
4. **Federation between instances.** Instances trust each other's identities and sync records. Nothing imports yet, and federation is a large protocol for a rare move.
5. **Two hops: a copy into the personal space by the person's act, then use in authorized workspaces (chosen).**

## Decision

Option 5.

1. **Two hops.** A transfer copies a record once from a team workspace into the personal space. An authorized workspace lets that copy shape answers there. Evidence never moves.
2. **What may be copied.**
   - Text that the person wrote.
   - Model text that the person confirmed word for word on a screen. The hash of the shown text proves it.
   - Closed fields: practice identity, outcome, period and counts.
3. **What never travels.** Model prose, noted records and evidence never travel. The person's **Keep** turns a noted record into a person-authored record (ADR 0132, proposed in #4865). Then **Take along** can transfer it.
4. **The copy keeps its source and the source's restriction in its own columns.** No transfer table exists.
5. **The source decides.** The export policy of each team workspace is Open (the default), Personal only or Closed.
   - Closed blocks even the person's confirmed words.
   - Personal only lets a record reach the personal space, never another team workspace.
6. **The destination decides what it receives:** all learning, or preferences only.
7. **The person decides for each workspace.**
   - Each team workspace has one toggle, "Use what travels with me here". It is on by default when the destination allows learning.
   - Each record has "Keep out of this space".
8. **A transfer is a separate, confirmed act.**
   - A save in a team workspace is the plain local save of ADR 0132 (proposed in #4865). It never transfers.
   - After the save, the entry offers **Take along**. Its card shows the exact words and the destinations, and the person confirms it.
   - Under Closed, the entry offers no **Take along** and says why.
9. **Learning arrives without its origin.** A run in the destination does not learn which team the record came from.
10. **Source restrictions travel with the record.** The server checks them at export and at each use in a destination.
    - At transfer, the authorship check passes only confirmed text that matches the shown hash.
    - At each use, the identifier check refuses a record that names a non-member of that destination.
    - Automatic context in another team workspace holds only closed fields and the person's confirmed words.
11. **Every move has a reverse.**
    - Undo removes the copy.
    - A recall by the source workspace moves its copies to `NEEDS_REVIEW`, with reason `RECALLED`.
12. **Providers.** The person sees the AI provider when they set up the personal space. A provider change notifies the person and pauses transfer until they confirm.
    - Local turns continue.
    - Imported context that the new provider may not read is withheld from it.
13. **Across instances, the person downloads their learning.** An import goes only to the personal space, with no permissions and no evidence.
    - The portable download carries only records whose source restriction lets them leave the instance. A Personal only record never crosses employers, so the download omits it.
    - The personal data access export stays a separate file ([ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md)). No import reads it.

### What this changes in other ADRs

- No accepted ADR changes. [ADR 0084](0084-every-statement-on-workspace-data-binds-its-workspace.md) stays, because each copy is a new row of one workspace.

## Consequences

- Good: a lesson follows the person from team to team and from employer to employer.
- Good: no model text and no evidence crosses a workspace boundary. The proof is a hash, not a classifier.
- Good: a team with client work sets Closed once, and nothing leaves.
- Bad: a lesson that the model wrote and the person did not confirm does not travel. The person must confirm it word for word first.
- Bad: a noted record never travels by itself. The person must select **Keep**, then **Take along**.
- Bad: a recall can move a record that the person relies on to review, without the person's act.
- Bad: a Personal only record stays on its instance, also when the person changes employer.

## Confirmation

Not enforced. The implementing issues add the checks below, and review of each implementing pull request catches a missing one. They are:

- An integration test fails when a record of a Closed workspace reaches another workspace, or its entry offers **Take along**.
- An integration test fails when a plain local save creates a copy in the personal space.
- A route test fails when a record whose text changed after it was shown transfers.
- A fixture test fails when a destination uses a record that names a person who is not its member.
- A fixture test fails when a portable download carries a Personal only record.
- A fixture test fails when a destination uses a record that its source restriction forbids.
- A fixture test fails when a noted record transfers without **Keep** and **Take along**.
- Integration tests fail when Undo leaves the copy, or a recall leaves a copy outside `NEEDS_REVIEW`.

## Amendment of 2026-12-05: disclose processing at use, and what stays when access ends

**Status of this amendment:** Accepted (Felix, 12-05 call) for AM-1 and C3.
Decision 12 is accepted with [ADR 0178](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md). That is a coordinator decision of 2026-12-08.

**Decision 12.** Hephaestus asks about a change at the point of use, as [ADR 0178](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md#decision) R3 defines for the personal scope.
Each AI result has a receipt from the events in the call ledger, as R9 defines.
It shows the purpose, processor organization and jurisdiction, model, payer, retention terms, audience and context used.

**AM-1: a person's own records do not travel, because they already belong to the account.** [ADR 0132](0132-personal-records-are-written-by-the-persons-act-or-noted-from-their-own-words.md), amendment of 2026-12-05, makes them account-owned.

- The two hops of decision 1 are retired for them. So are **Take along** (decision 8) and the copy into a personal space.
- Nothing is copied to keep a record.
- The export policy of decision 5 no longer decides whether the person keeps their own words. It still decides what a shared output may contain.
- A record reaches only turns whose audience is the person ([ADR 0131](0131-a-person-has-one-conversation-in-each-workspace-and-its-answers-stream.md), amendment of 2026-12-06). Retrieval grants no delivery to another audience.
- The portable download of decision 13 stays. An import goes to the account.
- Decisions 3, 4, 6, 7, 10 and 11 describe copies into another workspace. They no longer apply to a person's own records, because nothing is copied.

**C3: what stays when access to a source ends.**

- The conversation, independent guidance, and a confirmed AI-assisted goal that stands on its own stay.
- Slack-provided content is the exception. It leaves when Slack access ends ([ADR 0123](0123-slack-is-a-channel-into-the-one-conversation.md), amendment of 2026-12-06).
- A link or citation to the source shows "Source unavailable". New answers do not use the source.
- Only a passage that would itself reveal restricted material is handled. Such a part has the source as its origin.
  Examples are a quote block, an attachment or tool output ([ADR 0132](0132-personal-records-are-written-by-the-persons-act-or-noted-from-their-own-words.md) decision 3).
- New answers do not use that passage. The person's view hides it behind its "Source unavailable" mark.
- No blanket deletion, no retroactive rewrite, no copy into a personal space and no wholesale redaction.
- Erasure of a person keeps its own rules ([ADR 0140](0140-privacy-facts-go-to-a-journal-and-a-restore-reapplies-them.md)).

## Amendment of 2026-12-06: a missing origin is not a safeguard

**Status of this amendment:** Accepted (Felix, 12-05 call).

- **Decision 9 protects the source team.** A turn does not learn which team a record came from when it does not need to. This is not the reason that a reuse is safe.
- **The audience is the safeguard.** A person's own records and the sources of a turn reach only outputs whose readers may read them. Model text from one workspace never reaches a shared output of another workspace.
- **A removed citation changes nothing.** Model text from one workspace never becomes safe for another audience because its citation or origin is gone.
- **Automatic use is not a transfer.** A turn uses relevant sources that the person can access within a clear work context.
  [ADR 0131](0131-a-person-has-one-conversation-in-each-workspace-and-its-answers-stream.md), amendment of 2026-12-06, decides this (C1). The turn copies nothing permanently, and the use stops when access ends.

## Revisit trigger

- Several instances ask to exchange learning directly, and a person-held download is not enough.
- People often decline to confirm model text word for word, so useful lessons stay behind.

## Sources

- OpenAI, [Memory FAQ, Business version](https://help.openai.com/en/articles/9295112-memory-faq-business-version). Memories stay apart unless the person merges the workspaces. After a merge, only "supported saved memories" are "eligible to transfer". This confirms the person's act as the only path, with a narrow set of what moves.
- Regulation (EU) 2016/679, the [GDPR](https://eur-lex.europa.eu/eli/reg/2016/679/oj), Article 20. A person has the right to receive their data "in a structured, commonly used and machine-readable format". The portable download of decision 13 is that format for learning.
