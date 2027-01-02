---
"hephaestus": patch
---

Admins now see how Hephaestus deals with questions in comments and Slack channels. New metrics count how each question ended, how long a person waits for the first answer, and how long the oldest open question waits. Three alerts report questions that wait, fail or get their first answer late. If the tool of a question gives no answer for 24 hours, `provider_event.unanswered` has the reason `TOOL_UNREACHABLE`.
