#### 🔴 Install Hephaestus 1.0 with an empty database

- **When:** before the window, in the window
- **Action:** Download the practices you want to keep. [Install 1.0](https://docs.hephaestus.build/admin/upgrade-to-1-0) with an empty PostgreSQL 18 or 19 database. Check and publish each practice in the new workspace.
- **Helm:** Start with the 1.0 chart values. Omit `server.drainTimeoutSeconds`, `server.modelOutageWindowSeconds`, `priorityClasses.conversations`, `priorityClasses.reviews`, `config.publicActivity`, `config.mentorReviewEnabled` and `config.feedbackRetention`.
