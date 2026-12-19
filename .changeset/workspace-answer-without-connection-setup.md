---
"hephaestus": minor
---

**Self-hosters:** The answer for one workspace no longer says how its GitHub, GitLab, and Slack connections are set up. Workspace admins read this in the integrations catalog, which now says whether a connection is a GitHub App installation and whether it has a stored credential. A script that reads `installationId`, `installationLinkedAt`, `hasPersonalAccessToken`, `hasSlackToken`, `slackConnectionId` or `gitlabWebhookRegistered` from a workspace needs to read the workspace's connections instead.
