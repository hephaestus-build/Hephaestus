---
"hephaestus": minor
---

A person-data request now also lists and erases what the mentor's attempts for a person read: ids, revisions and times of the records behind each answer, never their text. A team review's records name no person, so they stay with the review and the team.

**Operators:** This upgrade is a stopped upgrade. Stop every server role, run the migration, then start all roles on the new release. A server of the previous release fails a person-data request that names one of the two new stores. See *Stop every role before person-data requests list the mentor's attempt records* in the migration guide.
