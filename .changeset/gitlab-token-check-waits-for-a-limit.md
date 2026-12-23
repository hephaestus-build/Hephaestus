---
"hephaestus": patch
---

While GitLab limits a token, Hephaestus does not run its regular check and does not renew it. It also does not change webhooks with this token. If a limit stops the renewal of a token, the change log of the connection does not say that the result is uncertain.
