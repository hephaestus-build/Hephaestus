---
"hephaestus": minor
---

Hephaestus keeps which members of a monitored Slack channel use Hephaestus and linked their Slack account. It starts after the channel gets the notice about who can read its threads. A person who leaves the channel, opts out or unlinks Slack is removed. **Operators:** Add the event `member_left_channel` to your Slack app, or apply the new manifest. Without it, the nightly Slack sync removes a person who left.
