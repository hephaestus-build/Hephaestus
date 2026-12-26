---
"hephaestus": patch
---

If the database connection stalls before the server records the result of a webhook, the server tries the event again after some minutes. Before, the event could wait until a restart.
