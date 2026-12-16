#### 🔴 Stop every role before private disagreements

- **When:** in the window
- **Action:** Stop every runtime role before the migration, start only servers of the new release, and roll forward instead of back.

The previous release shows workspace admins the reason of each disagreement for 30 days after it was written.
A server of that release that runs beside the new one, or a return to it after the upgrade, would show them the reasons that people wrote under the new promise that only they read them.
If the new release fails, roll forward to a release that fixes the problem.

Remove `disagreed` from queries for results and problems. The server ignores that parameter, so a client that still sends it can receive more rows than it expects. Reload open Practice reviews tabs after the upgrade.
