---
"hephaestus": minor
---

**Review drafts** now says for each new or changed practice whether it was tried on real work: not tried, trial running, tried with no answer, or tried with an answer. A trial still counts after you change a text that Hephaestus does not check with, such as **What good looks like**. A trial that was refused, stopped or failed no longer counts as an answer. You can still put a practice in use without a trial.

**API and MCP clients:** `trialState` replaces `tried` in the list of practice proposals and in the answer of `put_practice_in_use`. Its values are `NOT_TRIED`, `RUNNING`, `NO_ANSWER` and `ANSWERED`.
