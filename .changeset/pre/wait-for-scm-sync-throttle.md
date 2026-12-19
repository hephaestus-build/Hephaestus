---
"hephaestus": patch
---

GitHub and GitLab sync use the provider's retry deadline. Throttled reads no longer look like missing repositories, and sync waits for the deadline before sending another GraphQL request with the same credential.
