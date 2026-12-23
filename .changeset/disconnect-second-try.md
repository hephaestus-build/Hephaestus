---
"hephaestus": patch
---

Fixed: when GitLab, Slack or Outline changed while you disconnected it, a second try could fail in the same way until you reloaded the page. The page now reads the connection again after a failed disconnect, so the next try works. If the connection has already ended, the page shows it as not connected.
