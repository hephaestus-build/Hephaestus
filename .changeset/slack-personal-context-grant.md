---
"hephaestus": minor
---

A person can now allow the mentor to use their confirmed goals, agreements and recent results in direct messages with a workspace's Slack app, under the retention and export terms they read. Only the person can turn it on, in the Hephaestus web app, and they can turn it off at any time. Leaving the workspace, unlinking Slack, disconnecting the app or restoring a backup turns it off. A reply in Slack uses it only once the new mentor takes over Slack.

**Operators:** This upgrade is a stopped upgrade. Stop every server, run the migration, then start all servers on the new release. A server of the previous release fails an erasure that names the new person-data store. See *Stop every role before Slack personal context grants are stored* in the migration guide.
