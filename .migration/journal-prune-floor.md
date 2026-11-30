#### 🔴 Set a privacy journal retention longer than 24 hours

- **When:** before the window
- **Action:** If your values set `privacyJournal.retention` to 24 hours or less, set it to a longer value, or remove it to keep the default of 35 days.

A journal fact can commit up to 24 hours after the server records it. The journal now keeps each fact for at least that long, so that a restore can replay every fact that it lost. The server does not start with a retention of 24 hours or less. See [Privacy journal](https://docs.hephaestus.build/admin/upgrade-notes/privacy-journal).
