#### 🔴 Stop every role before Slack turns read only Slack

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

From this release on, a turn that a person starts in Slack reads only the Slack part of their conversation. The migration advances the scope epoch of each main conversation whose tree has a Slack entry. That withholds the earlier answers, tool results and summaries of those conversations from Hephaestus, because they can hold words from the app. No entry is deleted, the person's messages stay readable, and the app still shows every entry. A server of the previous release still builds a Slack turn from the whole conversation, and an answer that it writes after the migration is not withheld. So old and new servers cannot run together. The rollback stops: restore the verified pre-upgrade database backup to return to the earlier epochs.
