---
"hephaestus": minor
---

In **User settings › Active sessions**, each signed-in browser, browser extension or MCP client keeps one entry while its sign-in renews in the background. **Sign out** ends that session with every token it renewed through, also when the list was loaded before the last renewal. Before, a browser or extension that renewed its sign-in while the page was open could show again after you signed it out.

**API clients:** `GET /user/sessions` names each session by its `sessionId` and no longer returns `jti`. Sign a session out by that `sessionId`.

**Operators:** This upgrade is a stopped upgrade. Stop every server role, run the migration, then start all roles on the new release. A server of the previous release names sessions by their current token, so the new settings page cannot sign out a session that it lists. See *Stop every role before sessions keep one id while their sign-in renews* in the migration guide.
