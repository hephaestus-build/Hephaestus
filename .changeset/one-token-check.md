---
"hephaestus": patch
---

Hephaestus now checks a token the same way when you connect a tool and when you replace a token. If Outline refuses the key of a new connection, the answer says what is wrong with the key, as it already did for a replacement. Before, it was a server error without a reason.

A new GitHub token must now name the account that it belongs to. If it names none, the answer asks for a personal access token. If GitHub limits the requests or takes too long before Hephaestus knows whether the token reads a repository of the workspace, the stored token stays, and the answer does not blame the new one.

A new workspace, a reconnected GitLab group and a replaced token now give the same reasons. If GitLab limits the requests during one of them, the answer has the status 503 and says how long to wait. For a replacement it had the status 502 without a time.
