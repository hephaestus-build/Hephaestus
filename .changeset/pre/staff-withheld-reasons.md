---
"hephaestus": patch
---

As a workspace admin or owner, you still see that an observation of a personal review was withheld, but no longer which check it failed. The error of a practice script no longer shows on a personal review either. To read the error, try the practice: a trial shows it.

Hephaestus may not read some work, such as a thread in a paused Slack channel. An event for such work now shows that no practice could review it. To see whether a channel is paused, open its settings.

If you use the API, the `reason` of a practice or a planned pair in a personal review can be `RESULT_WITHHELD`. The same applies to `withheldReasons` in the trace of a piece of work. The `error` of a script in a personal review is `null`. An event with the reason `CONSENT_WITHHELD` is now `NO_ACTIVE_PRACTICE` with the state `WITHHELD`.
