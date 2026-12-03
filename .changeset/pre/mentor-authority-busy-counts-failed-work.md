---
"hephaestus": patch
---

`mentor_authority_busy_total` has a new outcome, `retried`. It counts a check whose caller tries again within its own short limit, such as a live conversation frame that waits out a short write. `HephaestusMentorAuthorityBusy` still reads only `busy`, so a frame that waits and is then sent does not fire it.
