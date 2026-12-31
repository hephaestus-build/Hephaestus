---
---

A session on the new runtime offers its model only tools that the server can serve. A refusal ends the call, and a turn ends after 40 requests to the model or one hour, also over new tries and restarts. No released version has these sessions.
The operator gets the alert `HephaestusSessionTurnsFailing` when the turns of these sessions fail or use all their steps.
