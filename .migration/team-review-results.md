#### 🔴 Stop every role before team questions, decisions and guidance are deleted

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup and run the migration. Start all roles on the new version.

The migration deletes this data of every team in every workspace:

- the questions that members asked about a team review, and the answers;
- the decisions that a team recorded, with their notes;
- the guidance that Hephaestus wrote for a team, with its earlier versions;
- the team feedback that Hephaestus wrote from one of these.

It also ends each finished data export of a person who asked a team question. That person can request a new export.
A person who wants to keep their own team questions can download a data export before the window.
That export does not hold the team decisions that the person recorded. Those are only in the answer to an access request, which the person downloads. Before the window, deliver each open access request and ask the person to download it.
The reviews and conversations of each person stay. The upgrade also deletes the team reviews themselves: see the entry about team projects.

A server of the previous release still reads and writes this data, so none can run beside the new release.
The new release cannot show or export the deleted data. The way back is the database backup from this window, with the previous release.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps.
