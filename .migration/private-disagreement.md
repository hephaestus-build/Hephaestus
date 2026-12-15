#### 🔴 Update scripts that read practice results and problems

- **When:** before the window, in the window, after the upgrade
- **Action:** Remove the disagreement fields and filters from staff API clients. Pause staff access to Practice reviews during a short off-peak rollout. Reload open Practice reviews tabs afterward.

The staff result detail omits `disagreements`. The problem list and detail omit `disagreedAt`.
Remove `disagreed` from queries for results and problems. The server ignores that parameter, so a client that still sends it can receive more rows than it expects.
Resume staff access when every server and web app instance runs the new release.
The person's own response stays available. This change needs no database migration.
