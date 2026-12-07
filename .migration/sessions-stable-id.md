#### 🔴 Stop every role before sessions keep one id while their sign-in renews

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

The migration gives every browser sign-in one session id that stays the same while its tokens renew. The session list and its **Sign out** use that id. A server of the previous release names each session by its current token instead. The new settings page cannot sign out a session that such a server lists, and that server cannot replay a browser sign-out that the new release journaled. No server of the previous release may run beside the new one.
