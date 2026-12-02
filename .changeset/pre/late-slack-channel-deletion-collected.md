---
"hephaestus": patch
---

When Slack reports a channel deletion late, the erasure now also erases the answers that used the channel's messages if the channel became active before the report arrived. Before, an activation after Slack's deletion time did not count, and those answers stayed. Erasure recovery after a restore repeats the same decision: the `slack.channel_erased` log event now carries `slack.channel.collected`, which you list as `collected` in the recovery manifest. See [Reapply erasures after a restore](https://docs.hephaestus.build/admin/erasure-recovery).
