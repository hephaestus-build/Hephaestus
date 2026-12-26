---
"hephaestus": patch
---

If the server stops after you connect GitHub, GitLab or Outline and before the first sync starts, it now remembers to start that sync.

When GitLab, Outline or Slack accepts the same token again, Hephaestus now also fetches what it missed in the meantime.
