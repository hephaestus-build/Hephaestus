---
"hephaestus": minor
---

The upgrade adds the store for a person's Helpful or Not helpful vote on one of Hephaestus's answers to them in the new conversation. A vote can be changed and removed, and removing it deletes its row. A person-data request lists and erases the votes, and a vote goes with its answer. Nothing sends a vote yet, so people see no change: the buttons come in a later release.

**Operators:** This upgrade is a stopped upgrade. Stop every server role, run the migration, then start all roles on the new release. A server of the previous release fails a person-data request that names the new store. See *Stop every role before person-data requests list a person's votes on Hephaestus's answers* in the migration guide.
