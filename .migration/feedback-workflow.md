#### 🔴 Stop every role for the feedback workflow upgrade

- **When:** in the window
- **Action:** Stop all runtime roles before the upgrade. Keep a verified database backup.

The upgrade ends each open run of the previous feedback writer. Its observations stay, and Hephaestus does not write feedback for that run again. The upgrade keeps the run for usage history under the review kind. It settles open model usage from those runs without a price.

The upgrade deletes the old writer's inputs, stored records and transcript parts. The transcript parts hold fingerprints and, for an unfinished run, can hold a model answer. The upgrade also removes the old record of which feedback writer each job used and why. Conversation messages stay in their own records.

Unread cards on the practice page and work copies that can still be sent stay. Conversation feedback stays when it has a receipt or when the outcome of a started write is still unknown. Earlier pieces in those conversations stay too. The upgrade deletes the remaining prepared conversation feedback and its withdrawal decisions and notes.

A download can expire when the upgrade removes a source in it. If that happens, request a new data export.
