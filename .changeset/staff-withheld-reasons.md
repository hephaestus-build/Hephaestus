---
"hephaestus": patch
---

As a workspace admin or owner, you now see that an observation of a personal review was withheld, but not every reason for it. You still see reasons such as missing checks, an unavailable model, or work outside the review scope. The same applies to why a personal review or its practice script stopped. The script’s error no longer shows there, nor in a trial of a practice on another person’s work. The review says so. To read the error, try the practice on your own work. Scans and reviews of teams you belong to show their reasons and script errors as before.

If you use the API, the `reason` of a practice and of a planned pair in a personal review, and `withheldReasons` in the trace of a piece of work, can be `RESULT_WITHHELD`. In a personal review, `stopReason` can be `null` for the same reasons, and the `error` and `noResultCause` of a script are always `null`. A script has a new field, `errorWithheld`, which is `true` when Hephaestus does not show its error. In a research dataset, a practice `reason` that admins do not see on a personal review is `UNLISTED_CODE`.
