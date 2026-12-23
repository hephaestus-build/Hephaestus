---
"hephaestus": patch
---

While GitLab limits a token, Hephaestus does not check or renew the token and does not change webhooks with it. If a limit stops the renewal of a token, the change log of the connection does not say that the result is uncertain.
