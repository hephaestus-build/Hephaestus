---
---

No user-facing effect. The removal of a webhook or a bot user at its provider stores the ID of the connection that requested it. Connections decides which resource another connection still holds, and which credential removes it. A disconnect deletes the stored webhooks of the connection when it records their removal.
