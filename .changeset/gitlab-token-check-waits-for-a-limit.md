---
"hephaestus": patch
---

While GitLab limits a token, Hephaestus does not run the daily check of the token, does not renew the token and does not change webhooks with it. The check of a token that an admin enters does not wait for the limit yet. If a limit stops the renewal of a token, the change log of the connection does not say that the result is uncertain.
