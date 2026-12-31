---
"hephaestus": minor
---

The database keeps the tables of Slack and Outline in schemas of their own, `slack` and `outline`, under shorter names. For example, `slack_message` is now `slack.message`. The rows, columns, constraints and indexes stay as they are. Nothing changes in the app.

**Operators:** Stop every role for the upgrade. If your own reports or scripts read the database, change the table names that the migration guide lists.
