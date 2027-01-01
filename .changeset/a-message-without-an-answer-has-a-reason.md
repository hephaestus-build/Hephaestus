---
"hephaestus": patch
---

Hephaestus now records why a message to it got no answer, for example because the message waited too long. Admins find the reasons in `provider_event.unanswered` and in the meter `integration_event_unanswered_total`. If your Slack account is not linked, Hephaestus says once a day how to link it, and not after each message.
