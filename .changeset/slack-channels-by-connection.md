---
"hephaestus": minor
---

Each Slack connection has its own list of channels in the API, at `/workspaces/{workspaceSlug}/connections/{connectionId}/channels`, and its own list of people who opted out, at `/opt-outs` of the same connection. Workspace admins can include up to 20 channels at once. If Slack does not answer completely, the search for channels says so instead of showing a short list. The former addresses below `/workspaces/{workspaceSlug}/slack/channels` are gone.
