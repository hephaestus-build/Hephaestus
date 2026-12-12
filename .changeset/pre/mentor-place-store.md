---
"hephaestus": minor
---

The upgrade adds the store for the places where a person talks to the mentor and for the messages that have no other home: a question that the person asks in the app, and the mentor's answer to it. These rows hold message text. A person-data request lists the text and erases it. A workspace purge deletes the workspace's places, and a Slack disconnect its Slack places. Nothing writes them yet, so people see no change.

**Operators:** This upgrade is a stopped upgrade. Stop every server role, run the migration, then start all roles on the new release. A server of the previous release fails a person-data request that names one of the two new stores. See *Stop every role before person-data requests list the mentor's places and messages* in the migration guide.
