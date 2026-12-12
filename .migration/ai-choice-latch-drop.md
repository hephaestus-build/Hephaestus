#### 🔴 Stop every role: no workspace requires an AI choice any more

- **When:** in the window
- **Action:** Follow [Stopped schema upgrades](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Before you start the new release, give the members of each team workspace the notice for its reviews.

The migration drops the setting that made a workspace require an AI choice. The previous release reads that column, and the same release removes it. A rolling upgrade needs a release between those two steps, which this change does not have.

After the upgrade, practice reviews of a team workspace run on its review model for every member. A member's **In-house** or **Cloud** choice no longer limits that model. A member without a choice also gets reviews. **No AI** still stops reviews and feedback about that member.
