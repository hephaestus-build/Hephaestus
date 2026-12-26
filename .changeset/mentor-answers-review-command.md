---
"hephaestus": patch
---

After you ask for a review with `/hephaestus review`, Hephaestus tells you if the review records that it could not write its comment. If nothing changed since the last review, the answer says that the observations still stand. It no longer says that the earlier feedback still applies.

The upgrade routes pending replies to the mentor. To roll back, restore the database backup from before the upgrade. The new event cannot identify which of the two earlier listeners a reply needs.
