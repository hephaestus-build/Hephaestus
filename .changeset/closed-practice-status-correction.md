---
"hephaestus": patch
---

The upgrade corrects the status of practices in reviews.
A practice whose run produced a result that Hephaestus then refused now reads as done, also in a review that still runs.
A practice whose run produced no result in a review that already ended now reads as withheld, with its reason.
A trial counts as finished only when its practice reads as done, so a practice version whose only trial produced no result no longer counts as tried.
It needs no operator action.
