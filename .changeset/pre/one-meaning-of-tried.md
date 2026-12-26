---
"hephaestus": minor
---

**Review drafts** now says for each new or changed practice whether it was tried on real work: not tried, trial running, tried with no answer, or tried with an answer. A trial still counts after you change a text that Hephaestus does not check with, such as **What good looks like**. Before, a trial that still ran, or that was refused, stopped or failed, looked the same as no trial. You can still put a practice in use without a trial.

**API and MCP clients:** `trialState` replaces `tried` in the list of practice proposals and in the answer of `put_practice_in_use`. Its values are `NOT_TRIED`, `RUNNING`, `NO_ANSWER` and `ANSWERED`.
