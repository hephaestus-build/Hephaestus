---
"hephaestus": minor
---

Workspace admins can now read one review as a single answer: what started it, each planned practice with its result or the reason why it has none, the feedback that came from it, and the comments on the work. API clients use `GET /workspaces/{workspaceSlug}/evaluation/traces/reviews/{reviewId}`. For a review of a person's own work, the answer has only its state and its day. How a person reacted to feedback is never part of it.
