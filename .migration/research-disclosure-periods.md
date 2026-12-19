#### 🔴 Update research file readers and check earlier copies

- **When:** before the window, after the upgrade
- **Action:** Update file readers for schema version 3. Delete earlier copies and close their datasets. Choose unused UTC days for each new export.

Before the upgrade, stop research exports. Earlier files can show private responses or another person's participation. Delete all copies and record closure under **Research datasets**. The upgrade cannot change downloaded files.

Schema version 3 replaces `counts` with `minimumParticipants`, the configured minimum. A review has no `subjectScope`, `subjectParticipants` or `usage`. Its practices omit `itemsListed`, `listingComplete` and `assignments`. Practice versions omit `number`. The cutoff is a UTC date.

After the upgrade, each workspace can export a UTC day only once. This includes days in earlier exports, even after closure. Save the file when you export it. Once the server records the export, it cannot issue another file for those days.

If recovery reports `COMPLETED_WITH_UNKNOWN_RELEASES`, check the dataset IDs in the recovery log with the research steward. Earlier entries without dates reserve all days through the UTC day of release. For recoveries before the server kept reservations, keep exports stopped in those workspaces until you can exclude every day of each missing release.
