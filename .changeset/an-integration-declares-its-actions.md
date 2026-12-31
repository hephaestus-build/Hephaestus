---
"hephaestus": minor
---

Each integration now declares what Hephaestus can do in its tool. The server no longer has a fixed list of action kinds, so a later release can add an action of a tool without a database change.

The integrations of GitHub, GitLab and Outline declare how to reply in a thread, to edit or delete an own reply, and to react. GitHub and GitLab also declare how to resolve and reopen an own thread. No part of this release takes these actions yet. A workspace admin can switch each one on or off through the API. In Outline, each one is off by default.

The list of held sends after a restore shows the stored name of a send as text. A name that this version does not know appears as **Other send**.
