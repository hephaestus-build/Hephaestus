---
"hephaestus": minor
---

You now decide where Hephaestus takes part with two switches: **Shared conversations**, which everyone who can read the work or the channel can read, and **Private conversations**, which only one person can read. Each workspace has both. Each connection has a switch for shared conversations, and Slack also has one for private conversations. Members can see the switches, and admins can change them. While a switch is off, Hephaestus writes nothing there. It still reads, and reviews still run. The fixed Slack reply about self-harm is the exception: it still goes out, also to a person whose Slack account is not linked. A message from before is not sent when you turn the switch on again.

These switches replace **Send feedback** and the question whether Hephaestus may comment on a connection. Shared conversations start off for each connection, so turn them on where Hephaestus should comment. For an AI client, `get_mentoring_settings` and `update_mentoring_settings` replace `get_feedback_settings` and `set_feedback_delivery`.
