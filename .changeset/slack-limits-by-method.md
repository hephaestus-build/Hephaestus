---
"hephaestus": minor
---

When Slack limits one method, such as the read of a channel's history, Hephaestus waits only with that method. Answers, notices and all other calls to the same Slack workspace go out at once. No call leaves before the time that Slack gave.

While a workspace is suspended, Hephaestus sends nothing in Slack for it, except to confirm that someone stopped the use of their messages. An answer that was still waiting is not sent after the workspace resumes. Personal data is still deleted.

**For operators:** the counter `slack_calls_limited_total` with the label `method` replaces the gauges `slack_api_ratelimit_throttles` and `slack_api_ratelimit_throttled_until_seconds`. The Slack page of a workspace still shows the latest wait.
