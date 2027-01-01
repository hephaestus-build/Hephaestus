---
"hephaestus": minor
---

You can now set how long Hephaestus keeps history and traces in the Helm chart. `config.historyMonths` covers feedback, Checks, saved cases, Slack messages and boards that members sent: 24 months by default, from 6 to 60. `config.traceDays` covers the trace of a review or turn: 90 days by default, from 7 to 180. A shorter period also deletes stored data that is older, and you cannot undo that. Boards that members already sent keep their period.

`HEPHAESTUS_FEEDBACK_RETENTION` had no effect any more and is gone. Leave `config.feedbackRetention` out of your chart values: the chart refuses it.
