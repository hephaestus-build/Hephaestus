---
"hephaestus": minor
---

Hephaestus now erases the stored documents of a deleted Outline collection also if the event of the deletion did not arrive. The next complete sync asks Outline, and a paused collection is included. This needs Outline 0.85 or later. With an earlier version, select **Remove and erase…** in the actions menu of the collection, as before.

**Operators:** Plan a short off-peak stop. Stop every role and verify the database backup before the migration. Start all roles on the new release.

A deleted collection now has the state **Deleted in Outline** in the list of the collections. It cannot be paused or resumed, and you can remove it. In the API, `state` of an Outline collection can now be `DELETED`. The request that changes the state still accepts only `ENABLED` and `PAUSED`, and answers 422 for a deleted collection.

A sync no longer erases a document that somebody restores from the archive while the sync runs. A sync that already read a document can no longer store it after its collection was deleted.
