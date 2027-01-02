---
"hephaestus": patch
---

When an admin reconnects Slack while Slack is still connected, the warning about the old token now ends, and removals that waited for a working token are tried again. The history of a connection now names the admin who replaced its token or API key. For a reconnected Slack, a new Outline API key and a new GitHub or GitLab token, the entry has the event `CREDENTIAL_REPLACED`.
