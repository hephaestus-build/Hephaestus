---
"hephaestus": minor
---

Current team members can still read their team's review results and Hephaestus's feedback on them. To ask about a result, open your own conversation with Hephaestus.
You can no longer ask a question or record a decision on the team page. Hephaestus no longer writes guidance for the team.
Links to earlier decisions no longer open.

The upgrade deletes the earlier questions, answers, decisions and guidance of every team. A finished data export that holds a member's question also ends. That person can request a new export. A new export has no `teamMessages` field and has the schema version 3.0.
It also deletes team feedback that Hephaestus wrote from one of them.

The API no longer accepts team questions or decisions. The discussion returns only review feedback.

**Operators:** Stop every role and verify the database backup before the upgrade. The upgrade deletes the team questions, answers, decisions and guidance for good, and only the backup brings them back.
