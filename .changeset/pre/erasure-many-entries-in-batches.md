---
"hephaestus": patch
---

Erasing many conversation entries at once, such as a person erasure or a removal of a long history, no longer holds the conversations for minutes on a deployment where most history is already erased. Hephaestus now redacts the entries in batches of 1,000, so the time grows with the number of entries, whatever the database's statistics say.
