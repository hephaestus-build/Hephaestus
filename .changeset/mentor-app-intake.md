---
"hephaestus": patch
---

No change for operators or people yet. The upgrade prepares the store for questions that a person asks Hephaestus in the app: a question in the person's own conversation, which belongs to no workspace, and a question in a workspace conversation. Each message gets its number in its conversation, and a question keeps the page it was asked from, which a person-data request lists and erases with the question. A workspace purge keeps a person's questions in that workspace, because the person owns their history with Hephaestus; it still removes the team questions and the Slack questions. Nothing asks through it yet.
