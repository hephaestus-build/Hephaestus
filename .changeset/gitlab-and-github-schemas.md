---
"hephaestus": minor
---

The database keeps the tables of each tool in a schema of its own: `github`, `gitlab`, `slack`, `outline` and `figma`. For example, `slack_message` is now `slack.message`. If you read the database with your own SQL, use the new names. Nothing changes in the app.
