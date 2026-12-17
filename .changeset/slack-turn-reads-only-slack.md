---
"hephaestus": patch
---

When you ask Hephaestus in a Slack direct message, it no longer reads what you asked Hephaestus in the app, its answers there, or the feedback words that it showed you there. What you said in the app stays in the app. If you have used Hephaestus in Slack before, it no longer reads its own earlier answers in your conversation, in the app or in Slack. It still reads your Slack messages.

**Operators:** This upgrade is a stopped upgrade. Stop every role, run the migration, then start all roles on the new release. A server of the previous release still builds a Slack turn from the whole conversation. See *Stop every role before Slack turns read only Slack* in the migration guide.
