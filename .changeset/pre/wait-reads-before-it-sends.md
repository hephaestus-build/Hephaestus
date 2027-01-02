---
"hephaestus": patch
---

If a message to GitHub, GitLab or Slack can have arrived, Hephaestus looks for it before it sends it again. It now also does this after the message waited for a rate limit or for Silent Mode. Before this change, such a wait could cause a second copy of the message.
