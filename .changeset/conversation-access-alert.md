---
"hephaestus": patch
---

The alert for busy access checks in conversations has a new name.
For operators, `HephaestusMentorAuthorityBusy` is now `HephaestusConversationAuthorityBusy`.
Its metric `mentor_authority_busy_total` is now `conversation_authority_busy_total`, with the same labels.
The server log record `mentor.authority.busy` is now `conversation.authority.busy`.
Change these names in your own dashboards, alert routes and log searches.
