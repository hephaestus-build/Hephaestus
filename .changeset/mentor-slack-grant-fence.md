---
"hephaestus": patch
---

The mentor now checks a person's personal context grant for their Slack DMs: it uses personal context only while the grant holds, and a revoked grant leaves the question to be answered from the default list. The mentor is not on yet, so nothing changes for people. `mentor_authority_busy_total` gains the guard `grant`, which `HephaestusMentorAuthorityBusy` reads like the other guards.
