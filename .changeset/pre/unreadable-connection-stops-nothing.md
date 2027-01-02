---
"hephaestus": patch
---

A stored Figma connection that this server cannot read, for example after a downgrade, no longer stops work on the other connections. Before, one such row could stop the hourly deletion of expired credentials and the replacement of the encryption key in every workspace, the list of workspaces of its members, and in its own workspace the integrations pages, the setup steps, Ask Hephaestus, the Slack sync, the erasure of an ended connection and the deletion of the workspace. The integrations pages do not show such a connection. The replacement of the encryption key includes its credential. The deletion of its workspace erases that credential, so Hephaestus cannot remove what the connection installed at the provider: remove it there yourself.
