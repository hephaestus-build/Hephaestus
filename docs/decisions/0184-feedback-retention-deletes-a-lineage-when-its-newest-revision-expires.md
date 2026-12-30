# ADR 0184: Feedback retention deletes a lineage when its newest revision expires

**Status:** Accepted
**Date:** 2026-12-09
**Authors:** Hephaestus maintainers
**Accepted by:** the coordinator, 12-09 (retention unit is the lineage)

**Amended:** 2026-12-28: no review makes a new quiet edit. The rules stay for the lineages that earlier releases stored.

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
5. **Quiet edits are retired.**
   The upgrade stops while an edit is open. It keeps existing receipts and comment addresses for correction and erasure.
   The retention and custody rules in this decision still apply to lineages that earlier releases stored.
6. **An erasure stays immediate.**
   An erasure that selects any revision selects its whole lineage at once, whatever the dates.
   The erasure's custody check and resume cover every row of the lineage (#6157).

## Consequences

- Good: a withdrawal stays in force for as long as any revision of its comment exists.
- Good: a delete never leaves a revision whose chain is cut.
- An edited feedback is kept until its newest revision passes the retention period.
  Once its oldest revision passes it, Hephaestus no longer edits it.
- Bad: an older revision lives as long as the newest revision of its lineage, at most two retention periods.
- Bad: an erasure removes the whole lineage, also later revisions that rest on other results.

## Confirmation

Integration tests fail when a lineage is deleted in parts.
`FeedbackLineageSql` holds the definition of a lineage, and `FeedbackLineages` locks one before each delete.

- Rules 2 to 4: `FeedbackRetentionIntegrationTest` and `EarlierEditIntegrationTest`.
- Rule 5: `EarlierEditIntegrationTest`.
- Rule 6: `CopiedWordsErasureIntegrationTest` for a person, `ProviderDerivedErasureIntegrationTest` for a disconnected source.

No test finds a new statement that deletes feedback by row. Review checks such a diff against this ADR.

## Revisit trigger

A lineage grows so long that the older revisions hold text much past the configured retention.

## Sources

- [GitHub Docs, Tracking changes in a comment](https://docs.github.com/en/communities/moderating-comments-and-conversations/tracking-changes-in-a-comment): a comment's edit history is kept with the comment.
- #5263, #6157, and their design reviews.
