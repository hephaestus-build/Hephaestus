---
"hephaestus": patch
---

An erasure recovery after a database restore now also reapplies account blocks, session revocations and research consent withdrawals that the restore undid. A restored session or token that a person or an administrator had ended stays ended, and a withdrawn research participation stays withdrawn.
