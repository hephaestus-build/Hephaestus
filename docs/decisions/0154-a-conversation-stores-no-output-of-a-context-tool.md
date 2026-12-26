# ADR 0154: A conversation stores no output of a context tool

**Status:** Proposed
**Date:** 2026-11-25
**Authors:** Felix T.J. Dietrich
**Amended:** 2026-11-29: decisions 2, 3 and 5 hold during a rolling upgrade ([#5158](https://github.com/hephaestus-build/Hephaestus/issues/5158))
**Amended:** 2026-12-24: decision 4 also covers the usage of the answers after a dropped summary
**Amended:** 2026-12-24: decision 5 marks every unredacted summary

**Amended by:** [ADR 0163](0163-the-mentor-builds-a-context-packet-from-current-source-refs.md) (exact coverage and freshness for mentor place summaries)

**Builds on:** [ADR 0128](0128-a-derived-record-keeps-its-basis-and-revocation-travels-by-generation.md) (refer, never copy), [ADR 0082](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0082-a-developer-has-one-heph-conversation-and-its-ledger-is-hephs-memory.md) (the ledger is Hephaestus's memory), [ADR 0096](0096-1-0-is-one-stopped-cutover-from-1-0-0-rc-1-and-keeps-nothing-for-0-x.md) (1.0 is a stopped cutover)

## Context

A conversation turn reads its sources with context tools: `read`, `bash`, `load_context`, and the retired `fetch_context`.
At `turn/end` the server stores each tool result as the agent sends it, output included (`conversation_entry.payload`).
A later turn replays the stored entries from the newest summary on.

The model sees that output for one more turn only.
When a later turn completes, the agent appends a note for each earlier result (`staleContextResults` in `turn.ts`).
A failed or stopped turn appends no notes, so its raw outputs stay in the replay.
An end that the server refuses as too large is sent again with notes (`withContextNotes`), which shows that a turn can do without its stored outputs.

When a source is erased, the copies of its words must go too.
Today a Slack disconnect and a person erasure redact the stored outputs, and the Slack copy retention redacts aged ones.
Other source erasures leave them.
A fence that erases them in the erasing transaction must order its locks against every turn write, eraser and listener.
Each design for it on #5118 opened a new interleaving. [#5158](https://github.com/hephaestus-build/Hephaestus/issues/5158) records them.

## Decision drivers

- An erasure is correct by construction, not by a lock order that each new eraser must keep.
- The words of a source have one home: the source (data minimisation).
- An answer reads current data, not a stale output.
- The replay path stays byte-stable for the provider's prompt cache.

## Considered options

1. **A lock fence around the stored outputs.** Each design opened a new interleaving. Each new eraser, turn path or listener can add one.
2. **Re-render a reference from the source at replay.** A `bash` output has no single source. A re-render also changes stored bytes between turns, which breaks the prompt cache.
3. **Cite each source with `basis_edge` and hide stale outputs on read** (ADR 0128). Pi's `read` and `bash` tools do not report which items they read, so a citation cannot be complete. The words also stay in the database until a sweep runs.
4. **The agent sends a note, and the server checks it byte for byte.** Two derivations, in TypeScript and Java, must agree on trimming, cutting, surrogates and the time format. A mismatch fails every attempt that hits it.
5. **The server writes the note.** Chosen.

## Decision

1. A stored context-tool result holds no output.
   Its message is exactly `{role, toolCallId, toolName, content, isError, timestamp}` and an optional numeric `durationMs`, with no `details`.
   Its `content` is one text block, which the server writes.
2. At `turn/end` the server stores each context-tool result as its note, whatever the agent sent.
   It keeps only the fields of decision 1 and drops `details` and every other field.
   A `context_edit` replacement keeps no text of the agent's, because Pi replays a replacement as the result's content.
   The path renders the note of its target in its place. A null replacement stays null.
   During a rolling upgrade, a sandbox of one release can end its turn on a server of the other release.
   A refusal would fail each such turn, and the stored row is the same either way.
3. The server derives the note from one call: the call with the result's `toolCallId`.
   It looks for that call in the nearest assistant message before the result.
   Pi pairs a result with its call in that message.
   A provider can use the same call id again in a later response.
   A result with no such call there, or with two, gets the note with `an earlier path` or an empty command, as in decision 5.
   The note forms:
   - ``[read <path>, read at <time>. This result is from an earlier turn and may be out of date; read it again for current data.]``
   - ``[bash `<command>`, run at <time>. This result is from an earlier turn and may be out of date; run it again for current data.]``
   - ``[load_context <path>, loaded at <time>. Each turn has a new context folder: load it again before you read the repository.]``
   - ``[fetch_context, run at <time>. This result is from an earlier turn; read the context folder for current data.]``, for stored rows only.

   `<path>` and `<command>` are the call's string arguments, cut at 200 Unicode code points with `…`.
   A missing argument gives `an earlier path` or an empty command.
   `<time>` is the result's timestamp, formatted as `Ddd YYYY-MM-DD HH:MM UTC` with an English weekday.
   Only the server's notes reach a model. The path renders each stored context-tool result as its note, also a row that an earlier server stored with its output.
   A server of the earlier release still replays such a row while a rolling upgrade runs.
   The path also renders a zero usage for each answer after a context-tool result in its turn, because that usage counted the outputs.
   The agent's `staleContextResults` and `withContextNotes` go in the release after.
4. A summary that the attempt appends after its question is an overflow summary, and can quote an output.
   The server does not store it.
   The path builder links the stored entries itself, so a dropped summary leaves no gap in the replay path.
   An answer after a dropped summary counted the shortened conversation in its usage.
   The server stores that usage as zero, so the next turn does not trust it.
   When the path is past the trigger, that turn compacts it before its prompt.
   Such an answer that stopped at the output limit is stored as complete, because Pi drops one whose output count is below the limit.
   A summary that the attempt appends before its question reads only stored entries, and is stored.
5. One migration converts the stored rows, in batches by id:
   - It rewrites each unredacted context-tool result, `fetch_context` included, to its note, and removes its `details`. It takes the call by `toolCallId` from the nearest assistant entry before the result, as decision 3 does. A result with no such call there, or with two, gets the note with `an earlier path` or an empty command. A redacted row stays as it is.
   - Each unredacted summary that does not hold the marker yet gets it as its text, in the payload and in `text`.
     The marker is ``[This summary could quote tool outputs that are no longer stored. Read the sources again for current data.]``
     No row says which summaries quote an output.
     A summary can quote an earlier summary, and the server stores the summary of a failed turn without the tool results of that turn.
     So the rule has no condition on ranges or on results, and a summary that quotes none also loses its text.
     The summary keeps its range and its `firstKeptEntryId`, and the row stays unredacted.
     So the replay still starts at that summary, and its size stays bounded.
     The next compaction updates the summary from the marker.
   - It ships in the release after the one whose server stores notes, so no live server stores a tool result with output after it.
     The server of that earlier release can still store a summary that was written during an answer.
     Before 1.0.0, each upgrade to a release stops every server before the migration, so that server stores none after it.
   - A restored database runs it again before the server serves, because the migrator applies every changeset that the database lacks.
   - It cannot be undone: the old outputs are the copies that this decision removes.
6. This ADR covers the output of context tools only. Other stored words keep their rules:
   - Hephaestus's own words keep the conversation retention. They are an answer, its thinking blocks, a tool call's arguments, and the command that a note repeats.
     They can repeat a source (cascade table, `DERIVED_ANSWER`, #4979).
   - The person erasure keeps its step for copying tool results (`ConversationToolResultCopyPersonDataStore`) unchanged.
     It selects the notes, and from them the answers and digests of their turn and after them.
     It searches the note's conversation and its threads, and also takes the summaries that cover those answers.
     It holds the context fence of the workspaces it selects and revokes their running turns' sandboxes, and its preparation removes the sandbox copies.
     - Update 2026-12-25 (#6506): an attempt can have a complete record of what it read. Then the step selects the attempt by that record, and not by its notes.
   - An entry written in a Slack channel belongs to the channel. A Slack disconnect or a channel erasure redacts it with the summaries that cover it (ADR 0128 decision 7).
   - A `search_conversation` result quotes the developer's own entries and goes with them.

## Consequences

- Good: a source erasure has no stored tool output to erase. The context change revokes the sandboxes, which hold the only live output.
- Good: no stored row holds the output of a context tool after the migration.
  The Slack copy retention and the Slack disconnect still select rows by tool name (`COPIES_PERSON_DATA`).
  They stay: the redaction time of those rows bounds the answers that a disconnect or channel erasure erases, and redacting a note costs nothing (#5158).
  The person erasure keeps its step (decision 6).
  The notes lead it to the answers that can repeat the person's data.
- Good: an answer that needs a file reads its current version.
- Bad: a turn reads a file again when the previous turn read it. This costs one tool call and its tokens.
  Every later turn already pays this cost today.
- Bad: no running check measures answer quality. The release evaluation cases of [ADR 0142](0142-a-maintainer-signs-a-manual-release-check-and-an-offline-simulation-checks-contact.md) include short multi-turn cases, but `eval:golden` does not exist yet. We accept the risk until they run. Then one case asks a follow-up question about a file that the previous turn read.
- Bad: the migration removes stored outputs and older summaries for good.
  The messages stay. Hephaestus knows less about the older part of a long conversation until it reads the sources again.

## Confirmation

The tests below enforce decisions 1 to 5.

- A server test: `turn/end` stores the note for a context-tool result with output, with `details` and with unknown fields, and keeps `durationMs`.
  It stores a `context_edit` replacement without the agent's text and keeps a null replacement.
  The next turn's path renders a result that an earlier server stored with its output as its note.
- A server test: `turn/end` drops an overflow summary and keeps a pre-prompt summary. The next turn's context holds the question.
- A server test: `turn/end` takes each note from the call in the nearest assistant message.
  It does so also when an earlier message used the same call id.
- A database test (`StoredToolOutputMigrationTest`): the migration and `ContextToolNotes` write the same note for the same rows, for each context tool, a result with `details` and a `fetch_context` result.
  Each unredacted summary holds the marker and keeps its range and its `firstKeptEntryId`, also a thread summary and the summary of a failed turn with no stored result.
  A redacted row stays, and no other row changes.
  A run that stopped between two batches finishes on its next start, and a further run changes nothing.
- A server test: a person erasure that started before the migration and goes on after it redacts the converted rows and the marked summaries.
- An agent test: a turn whose request overflowed is answered. The next turn is past the trigger and compacts before its prompt, although the summary of that overflow is not stored.
- `CascadeTableTest`: the `SOURCE_ERASURE × CONVERSATION_COPY` cell cites these tests for the scope that they prove.

## Revisit trigger

A release evaluation case shows answers that degrade because a turn lacks the previous turn's outputs.

## Sources

- [GDPR Art. 5(1)(c)](https://eur-lex.europa.eu/legal-content/EN/TXT/?uri=CELEX:32016R0679): data minimisation. An output that nothing reads is not necessary for the purpose.

## Update — 2026-12-25: an erased tool result still leads to the answers after it

The consequences say that the redaction time of the tool result rows bounds the answers that a disconnect or channel erasure erases.
That is no longer so.
The Slack retention erases a tool result after 30 days by default, and the answers after it can repeat a source for as long as they stay.
An erased row keeps its tool name, its place and its creation time.
So a person erasure, a Slack disconnect and a channel erasure now also follow the erased rows to the answers after them.
A channel erasure takes only the answers after a result from its first activation since the latest registration.
A Slack disconnect takes only the answers after a result from the first activation of any channel of the workspace.
A result from before that cannot hold what the source gave since.
A channel removal before this change left the answers after erased rows of its own period, and a second removal of the same channel does not reach them.
A person erasure now also selects each workspace that was connected to the person's Slack workspace and ever read a channel.
The tests are `ConversationBasisIntegrationTest` and `ConversationTurnPersonErasureIntegrationTest`.
