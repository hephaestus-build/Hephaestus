---
"hephaestus": patch
---

Connecting a source, or moving a token connection to another spelling of its server, could stop with a database deadlock.
This happened while a GitLab member event and a deletion of someone's data ran at the same time.
Now each one waits for the other, and all of them complete.
