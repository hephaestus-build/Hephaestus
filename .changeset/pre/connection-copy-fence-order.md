---
"hephaestus": patch
---

Connecting, reconnecting or resuming a source could stop with a database deadlock.
This happened when someone's data was being deleted while a GitLab member event, Slack message or Outline document of theirs arrived.
Now each one waits for the other, and all of them complete.
