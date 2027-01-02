---
"hephaestus": minor
---

Workspace admins can now read the trace of a review in one response. It shows what started the review and each planned practice’s result or the reason it has none. It also shows feedback and comments on the work. API clients use `GET /workspaces/{workspaceSlug}/evaluation/traces/reviews/{reviewId}`. For a personal review, admins see only its state and day. The trace never shows how a person reacted to feedback.
