---
"hephaestus": patch
---

If the database connection stalls before the server records the result of a webhook, the server no longer holds the event until a restart. Its hold on the event can now expire.
