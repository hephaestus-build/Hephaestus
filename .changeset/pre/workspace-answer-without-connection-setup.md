---
"hephaestus": minor
---

**API clients:** `GET /workspaces/{workspaceSlug}`, and each answer that returns a workspace after a change, no longer says how the workspace's GitHub, GitLab, and Slack connections are set up: `installationId`, `installationLinkedAt`, `hasPersonalAccessToken`, `hasSlackToken`, `slackConnectionId` and `gitlabWebhookRegistered` are gone. A workspace admin reads `managedAtProvider`, `credentialsStored` and `connectionId` from `GET /workspaces/{workspaceSlug}/connections/catalog`, the installation ID and the link time from `GET /workspaces/{workspaceSlug}/connections/{id}`, and whether the webhook is registered from `GET /workspaces/{workspaceSlug}/connections/{connectionId}/sync`.
