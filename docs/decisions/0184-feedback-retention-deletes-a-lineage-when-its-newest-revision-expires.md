# ADR 0184: Feedback retention deletes a lineage when its newest revision expires

**Status:** Accepted
**Date:** 2026-12-09
**Authors:** Hephaestus maintainers
**Accepted by:** the coordinator, 12-09 (retention unit is the lineage)

**Relates to:** [ADR 0105](0105-generated-text-carries-a-signed-provenance-record.md) (the signed text of feedback)

## Context

A quiet edit is a new feedback row that replaces an earlier one on the same provider comment.
Its `replaces_id` and its `composition.editOf` name the earlier row.
What a person sees comes from the whole chain: `FeedbackVisibilitySql.LATEST` walks up the quiet edits and takes the nearest withdrawal or restore.
Delivery works on the chain too: an edit takes over its predecessor's provider comment.

Retention deleted each row by its own age.
The oldest revision goes first, its decisions cascade away, and the edits lose their link.
A withdrawn edit then shows again (#5263), and an erasure that removes only one revision does the same (#6157).
Four designs that keep per-revision retention failed review: each row delete reaches neighbours outside its own lock set and custody.

## Decision drivers

- A withdrawn revision never shows again, in the product or in an export.
- An erasure removes a person's feedback at once and completely.
- Retention adds no new model to delivery, repair, threads or audiences.
- No text outlives a bound that an operator can state.

## Considered options

1. **Per-revision retention (as before).** Rejected: visibility and delivery belong to the chain, so a row deleted alone breaks the revisions that stay.
2. **Redact each revision at its own date, and model the lineage in every subsystem.** Rejected: the redacted rows stay actionable, and delivery, repair, threads, audiences and erasure would each need a lineage model.
3. **Retain the lineage as one unit.** Chosen. GitHub keeps a comment's edit history with the comment, not by the age of each edit.

## Decision

1. **A lineage** is a connected set of feedback rows in one workspace, joined by quiet-edit links.
   A quiet-edit link is a row on `ON_WORK` whose `replaces_id` and `composition->>'editOf'` name the same row.
   A row with no such link is a lineage of one.
2. **Retention deletes a whole lineage** when its newest revision passes the cutoff (`COALESCE(delivered_at, created_at)`).
   Until then, every revision stays whole.
3. **Retention deletes a lineage in one locked step.**
   It locks every row that the delete writes, in UUID order: the lineage, and each row whose `replaces_id` the delete clears.
   It checks the rows again under the lock. If a new row needs a lock, retention leaves the batch for the next run.
4. **Custody holds the whole lineage.**
   A lineage waits while any of its rows has an unresolved provider copy, or a send or thread action that has not ended.
5. **A lineage closes to quiet edits once its oldest revision passes the cutoff.**
   A review may then not quietly edit any revision of it, and posts new feedback instead, which starts a new lineage.
   A revision whose predecessor was deleted, by retention or by an erasure, has lost its oldest date, so its lineage is closed.
   Two points enforce it:
   - the edit check, `FeedbackRepairService.revision`, which the composer's check and publication and result admission's repair use;
   - send admission, `FeedbackOwnCopyEditor.edit` and `FeedbackSendTransactions.admit`.
     They withhold each write that has not started with the reason `LINEAGE_CLOSED`. A later review then posts new feedback.
     When the send ends, it also withholds for this reason each copy that no provider holds, also a copy that failed, so no retry writes it.

   A replay of an edit that was already accepted is no new edit, and rule 5 does not refuse it.
   A write that started before the cutoff is not refused, because the provider can hold it. Its receipt is recorded when it confirms.
   While Silent Mode is off, that confirmation takes at most about 64 minutes of retries.
   The send has 8 attempts. It rereads after 30 s, or after a backoff of 30 s that doubles up to a cap of 1 h.
   Add the time that Silent Mode stays on. Time while the server is down is not counted.
   So the oldest revision's text is kept for at most one retention period, plus the edit window, plus this confirmation time.
   The edit window is at most one retention period.
   A custody hold (rule 4) is outside this bound: deleting then would lose track of a copy outside Hephaestus.
6. **An erasure stays immediate.**
   An erasure that selects any revision selects its whole lineage at once, whatever the dates.
   The erasure's custody check and resume cover every row of the lineage (#6157).

## Consequences

- Good: a withdrawal stays in force for as long as any revision of its comment exists.
- Good: a delete never leaves a revision whose chain is cut.
- An edited feedback is kept until its newest revision passes the retention period.
  Once its oldest revision passes it, Hephaestus no longer edits it and posts new feedback instead.
- Bad: an older revision lives as long as the newest revision of its lineage, at most two retention periods.
- Bad: an erasure removes the whole lineage, also later revisions that rest on other results.

## Confirmation

Integration tests fail when a lineage is deleted in parts.
`FeedbackLineageSql` holds the definition of a lineage, and `FeedbackLineages` locks one before each delete.

- Rules 2 to 4: `FeedbackRetentionIntegrationTest` and `FeedbackRepairIntegrationTest`.
- Rule 5: `FeedbackRepairIntegrationTest`.
- Rule 6: `CopiedWordsErasureIntegrationTest` for a person, `ProviderDerivedErasureIntegrationTest` for a disconnected source.

No test finds a new statement that deletes feedback by row. Review checks such a diff against this ADR.

## Revisit trigger

A lineage grows so long that the older revisions hold text much past the configured retention.

## Sources

- [GitHub Docs, Tracking changes in a comment](https://docs.github.com/en/communities/moderating-comments-and-conversations/tracking-changes-in-a-comment): a comment's edit history is kept with the comment.
- #5263, #6157, and their design reviews.
