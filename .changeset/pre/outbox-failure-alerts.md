---
"hephaestus": minor
---

Two new alerts tell you when sends fail or never end.
`HephaestusOutboxFailing` fires when three emails, comments, Slack messages or issue writes of one kind failed for good in one day.
`HephaestusOutboxWaitingLong` fires when an action is still open two days after Hephaestus admitted it.
