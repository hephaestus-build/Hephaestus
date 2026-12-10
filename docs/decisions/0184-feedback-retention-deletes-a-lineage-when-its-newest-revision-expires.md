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
3. **Retain the lineage as one unit.** Chosen. GitHub keeps a comment's edit history for as long as the comment exists, and deletes it with the comment.

## Decision

1. **A lineage** is a connected set of feedback rows in one workspace, joined by quiet-edit links.
   A quiet-edit link is a row on `ON_WORK` whose `replaces_id` and `composition->>'editOf'` name the same row.
   A row with no such link is a lineage of one.
2. **Retention deletes a whole lineage** when its newest revision passes the cutoff (`COALESCE(delivered_at, created_at)`).
   Until then, every revision stays whole.
3. **Retention deletes a lineage in one locked step.**
   It locks every row that the delete writes, in UUID order: the lineage, and each row whose `replaces_id` the delete clears.
   It rechecks the lineage after the lock, and it skips the lineage when the rows changed.
4. **Custody holds the whole lineage.**
   A lineage waits while any of its rows has an unresolved provider copy, or a send or thread action that has not ended.
5. **A lineage closes to quiet edits once its oldest revision passes the cutoff.**
   A review may then not quietly edit any revision of it, and posts new feedback instead, which starts a new lineage.
   The one place that decides a quiet edit enforces this: the edit check of result admission (`ResultAdmissionService.java:448`) and the edit check of `FeedbackRepairService.java:207`.
   So the oldest revision's text is kept for at most one retention period plus the edit window, and the edit window is at most one retention period.
6. **An erasure stays immediate.**
   An erasure that selects any revision selects its whole lineage at once, whatever the dates.
   The erasure's custody check and resume cover every row of the lineage (#6157).

## Consequences

- Good: a withdrawal stays in force for as long as any revision of its comment exists.
- Good: a delete never leaves a revision whose chain is cut.
- An edited feedback is kept until its newest revision passes the retention period.
  Once its oldest revision passes it, Hephaestus no longer edits it and posts new feedback instead.
- Bad: an older revision lives as long as the newest revision of its lineage, at most two retention periods.

## Confirmation

Not enforced. The retention change (#5263) and the erasure change (#6157) each add the tests that fail when a lineage is deleted in parts.
Until then, review checks a diff against rules 2 to 6.

## Revisit trigger

A lineage grows so long that the older revisions hold text much past the configured retention.

## Sources

- [GitHub Docs, Tracking changes in a comment](https://docs.github.com/en/communities/moderating-comments-and-conversations/tracking-changes-in-a-comment): a comment's edit history stays with the comment until someone deletes a revision or the comment.
- #5263, #6157, and their design reviews.
