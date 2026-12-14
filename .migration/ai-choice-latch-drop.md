#### 🔴 Stop every role: no workspace requires an AI choice any more

- **When:** in the window
- **Action:** Follow [Stopped schema upgrades](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Before you start the new release, give the members of each team workspace the notice for its reviews.

Before the upgrade, check **Ask Hephaestus** under **Administration** > **AI models**. If the only ready assignment is **Not declared**, set up an **In-house** or **Cloud** assignment to keep conversations available. No member's choice permits a **Not declared** assignment for conversations.

The migration drops the setting that made a workspace require an AI choice. The previous release reads that column. Stop every role before the migration so that no process can try to read the column after its removal.

After the upgrade, practice reviews of a team workspace run on its review model for every member. A member's **In-house** or **Cloud** choice no longer limits that model. A member without a choice also gets reviews. **No AI** still stops reviews and feedback about that member.
